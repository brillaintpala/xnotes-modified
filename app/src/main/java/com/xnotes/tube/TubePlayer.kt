@file:OptIn(UnstableApi::class)

package com.xnotes.tube

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import com.xnotes.platform.AudioPositions
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How the picture fills the space it has. */
enum class TubeFit(val label: String) { FIT("Fit"), FILL("Fill"), ZOOM("Zoom") }

/** Where the video is on screen: in Study Tube, over everything, or in the small window beside a note. */
enum class TubePlace { PANE, FULL, MINI }

/**
 * Study Tube's player, one for the whole app: a lecture goes on when its tab is left, when a note is
 * opened over it and with the screen off, and it is the same playback in every place it is shown.
 * Used from the main thread only.
 */
object TubePlayer {

    private val scope = MainScope()
    private var app: Context? = null
    private var exo: ExoPlayer? = null

    /** What the notification and the headset's buttons reach the player by, while there is one. */
    internal var session: MediaSession? = null
        private set

    private var streams: TubeStreams? = null

    /** What the video on screen is being played from. */
    val currentStreams: TubeStreams? get() = streams

    /** The adverts of this video still to be skipped, and the video they were asked for. */
    private var adverts: List<LongRange> = emptyList()
    private var advertsOf: TubeVideo? = null
    private var ticker: Job? = null

    /** Whether the way out was taken: YouTube's playlist for its files, H.264 for every other codec. */
    private var playlist = false
    private var plain = false
    private var renewedAt = 0L

    /** Whether the app is off screen, where only the sound is worth fetching. */
    private var hidden = false

    var video by mutableStateOf<TubeVideo?>(null)
        private set

    /** Whether it plays, or will once enough has loaded. */
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var live by mutableStateOf(false)
        private set

    /** Width over height of the picture. */
    var ratio by mutableFloatStateOf(WIDE)
        private set

    var speed by mutableFloatStateOf(1f)
        private set
    var looping by mutableStateOf(false)
        private set
    var fit by mutableStateOf(TubeFit.FIT)
    var locked by mutableStateOf(false)

    /** The quality asked for, [TubeStreams.AUTO] for whatever the connection carries, and the one on screen. */
    var quality by mutableIntStateOf(TubeStreams.AUTO)
        private set
    var shownQuality by mutableIntStateOf(0)
        private set
    var qualities by mutableStateOf<List<Int>>(emptyList())
        private set

    /** The soundtracks to choose from, and the language picked; empty is the one it was recorded in. */
    var soundtracks by mutableStateOf<List<Rendition>>(emptyList())
        private set
    var soundtrack by mutableStateOf("")
        private set

    var skipping by mutableStateOf(true)
        private set

    /** Elapsed-realtime moment the sleep timer pauses the video at, or null while it is off. */
    var sleepUntil by mutableStateOf<Long?>(null)
        private set

    /** A–B repeat: the two ends chosen, in ms. Both set means the video loops between them. */
    var repeatA by mutableStateOf<Long?>(null)
        private set
    var repeatB by mutableStateOf<Long?>(null)
        private set

    /** Something the player did by itself, to be told in passing. */
    var notice by mutableStateOf<String?>(null)

    var fullscreen by mutableStateOf(false)

    /** Whether Study Tube is open, whether a note is open over it, and whether the video was made small to see its lists. */
    var paneOpen by mutableStateOf(false)
    var paneCovered by mutableStateOf(false)
    var minimized by mutableStateOf(false)

    val place: TubePlace
        get() = when {
            fullscreen -> TubePlace.FULL
            paneOpen && !paneCovered && !minimized -> TubePlace.PANE
            else -> TubePlace.MINI
        }

    /** Makes the video large again: in Study Tube when that is on screen, and over everything when it is not. */
    fun enlarge() {
        minimized = false
        fullscreen = !paneOpen || paneCovered
    }

    val positionMs: Long get() = exo?.currentPosition ?: 0L

    /** Plays [video] from its [streams], from where it was left the last time. */
    fun open(context: Context, video: TubeVideo, streams: TubeStreams) {
        val player = exo ?: create(context.applicationContext)
        remember()
        this.video = video
        this.streams = streams
        adverts = emptyList()
        advertsOf = null
        playlist = false
        plain = false
        renewedAt = 0
        minimized = false
        ratio = WIDE
        durationMs = streams.durationMs
        shownQuality = 0
        qualities = streams.qualities
        soundtracks = streams.languages
        setLoop(false)
        clearRepeatRange()
        if (!local) TubeHistory.touch(video, AudioPositions.get(key(video)).toLong())
        start(AudioPositions.get(key(video)).toLong())
        // Not before: a pause notes down the place reached, which until here is the last video's.
        player.playWhenReady = !hidden
        TubeCaptions.open(context, streams.captions)
        findAdverts()
        startService()
    }

    /**
     * Plays a video file from this device in the same player: no gate, no YouTube — the same
     * picture, the same controls, the same small window over the notes.
     */
    fun openLocal(context: Context, file: java.io.File) {
        val uri = android.net.Uri.fromFile(file)
        val video = TubeVideo(
            id = "local/${file.absolutePath}",
            url = uri.toString(),
            title = file.nameWithoutExtension,
            channel = "On this device",
            seconds = 0L,
            live = false,
            detail = com.xnotes.platform.DeviceFiles.sizeLabel(file.length()),
            thumbnail = null,
        )
        val streams = TubeStreams(
            pictures = emptyList(),
            sounds = emptyList(),
            hls = null,
            whole = uri.toString(),
            captions = emptyList(),
            durationMs = 0L,
            live = false,
        )
        open(context, video, streams)
    }

    /** Whether what plays is a file on this device rather than something from YouTube. */
    val local: Boolean get() = video?.id?.startsWith("local/") == true

    /** Has SponsorBlock say where this video's adverts are. It is asked once, and not at all while they are to be played. */
    private fun findAdverts() {
        val video = video ?: return
        if (!skipping || advertsOf === video || local) return
        advertsOf = video
        scope.launch {
            val found = SponsorSegments.of(video.id)
            if (this@TubePlayer.video === video) adverts = found
        }
    }

    /** Has [TubeService] take over the playback once the app leaves the screen. Android only lets it start before that. */
    private fun startService() {
        val context = app ?: return
        if (!hidden) runCatching { context.startService(Intent(context, TubeService::class.java)) }
    }

    private fun create(context: Context): ExoPlayer {
        app = context
        val saved = prefs(context)
        quality = saved.getInt(KEY_QUALITY, TubeStreams.AUTO)
        soundtrack = saved.getString(KEY_SOUNDTRACK, null).orEmpty()
        skipping = saved.getBoolean(KEY_SKIP, true)
        val player = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // What was just heard is kept, so going back over it needs no loading.
            .setLoadControl(DefaultLoadControl.Builder().setBackBuffer(BACK_BUFFER_MS, true).build())
            .setSeekBackIncrementMs(SEEK_MS)
            .setSeekForwardIncrementMs(SEEK_MS)
            .build()
        player.setPlaybackSpeed(speed)
        player.addListener(listener)
        exo = player
        val session = MediaSession.Builder(context, player).setId(SESSION)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            session.setSessionActivity(PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        this.session = session.build()
        return player
    }

    private fun start(at: Long) {
        val player = exo ?: return
        val video = video ?: return
        val streams = streams ?: return
        error = null
        applyChoices()
        // Left to itself a video starts at its beginning, and a live one at what is said right now.
        player.setMediaSource(TubeSources.of(app ?: return, video, streams, playlist), if (at > 0 && !streams.live) at else C.TIME_UNSET)
        player.prepare()
    }

    /** Hands the quality and soundtrack picked to the player, and leaves the picture out while nobody sees it. */
    private fun applyChoices() {
        val player = exo ?: return
        val sizes = streams?.limits(quality)
        val choices = player.trackSelectionParameters.buildUpon()
            .setMinVideoSize(sizes?.minWidth ?: 0, sizes?.minHeight ?: 0)
            .setMaxVideoSize(sizes?.maxWidth ?: Int.MAX_VALUE, sizes?.maxHeight ?: Int.MAX_VALUE)
            .setPreferredVideoMimeType(MimeTypes.VIDEO_H264)
            .setPreferredAudioLanguage(soundtrack.ifEmpty { null })
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, hidden)
        // More lines than the screen has are only given when they are asked for.
        if (quality == TubeStreams.AUTO) choices.setViewportSizeToPhysicalDisplaySize(true) else choices.clearViewportSizeConstraints()
        player.trackSelectionParameters = choices.build()
    }

    fun toggle() {
        val player = exo ?: return
        when {
            error != null -> retry()
            ended -> {
                player.seekTo(0)
                player.play()
            }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }

    fun pause() {
        exo?.pause()
    }

    fun seekTo(ms: Long) {
        val player = exo ?: return
        player.seekTo(if (durationMs > 0) ms.coerceIn(0, durationMs) else ms.coerceAtLeast(0))
    }

    fun seekBy(ms: Long) = seekTo(positionMs + ms)

    fun setPlaybackSpeed(speed: Float) {
        this.speed = speed
        exo?.setPlaybackSpeed(speed)
    }

    /** Plays at [speed] while a finger is held on the picture, and as before once this is null. */
    fun hold(speed: Float?) {
        exo?.setPlaybackSpeed(speed ?: this.speed)
    }

    /** The sleep timer: pause the video after [minutes], or [null] to turn it off. */
    fun setSleep(minutes: Int?) {
        sleepUntil = minutes?.let { android.os.SystemClock.elapsedRealtime() + it * 60_000L }
    }

    /**
     * A–B repeat, the way lessons are drilled: the first call takes the moment heard as A, the
     * second as B and starts looping between them, the third turns it off.
     */
    fun markRepeatPoint() {
        val at = positionMs
        when {
            repeatA == null -> repeatA = at
            repeatB == null && at > (repeatA ?: 0L) -> repeatB = at
            else -> {
                repeatA = null
                repeatB = null
            }
        }
        notice = when {
            repeatA == null -> "A–B repeat off"
            repeatB == null -> "A set · play to the end of the part and tap again"
            else -> "Repeating between the two points"
        }
    }

    fun clearRepeatRange() {
        repeatA = null
        repeatB = null
    }

    /**
     * Whether the video starts again when it ends. The player's own repeat-one mode is not used:
     * with the hand-built DASH presentation it overshoots the end and freezes on the last frame,
     * so the loop is an ordinary seek back to the start when the end arrives.
     */
    fun setLoop(on: Boolean) {
        looping = on
        exo?.repeatMode = Player.REPEAT_MODE_OFF
    }

    fun pickQuality(quality: Int) {
        this.quality = quality
        app?.let { prefs(it).edit().putInt(KEY_QUALITY, quality).apply() }
        applyChoices()
    }

    fun pickSoundtrack(language: String) {
        soundtrack = language
        app?.let { prefs(it).edit().putString(KEY_SOUNDTRACK, language).apply() }
        applyChoices()
    }

    fun setSkipAdverts(on: Boolean) {
        skipping = on
        app?.let { prefs(it).edit().putBoolean(KEY_SKIP, on).apply() }
        findAdverts()
    }

    /** Turns the video down while its captions are read out over it. */
    internal fun duck(on: Boolean) {
        exo?.volume = if (on) DUCKED else 1f
    }

    /** The view the picture is in, so re-compositions do not re-attach what is attached already. */
    private var attached: View? = null

    /** Shows the picture in [view], a surface or a texture, in place of wherever it was. */
    fun attach(view: View) {
        if (attached === view) return
        val changing = attached != null
        attached = view
        val player = exo
        when (view) {
            is SurfaceView -> player?.setVideoSurfaceView(view)
            is TextureView -> player?.setVideoTextureView(view)
        }
        // A new output starts with nothing in it, and a paused video sends no frames: asking for
        // the frame at the place it stands is what puts the picture in the floating window again.
        if (changing && player != null && !playing && error == null) player.seekTo(player.currentPosition)
    }

    /** [view] is going; if the picture has moved on to another already, that one keeps it. */
    fun detach(view: View) {
        // Only the view the picture is actually in lets go of it: a view that has been replaced
        // must not clear its successor's output — that is what left the floating window black.
        if (attached !== view) return
        attached = null
        when (view) {
            is SurfaceView -> exo?.clearVideoSurfaceView(view)
            is TextureView -> exo?.clearVideoTextureView(view)
        }
    }

    /** The app went off screen, or came back to it. */
    fun setHidden(hidden: Boolean) {
        if (this.hidden == hidden) return
        this.hidden = hidden
        if (exo == null) return
        if (hidden) remember() else startService() // Android may have ended it while nothing played
        applyChoices()
    }

    /** Stops for good, and lets go of everything the player holds. */
    fun close() {
        remember()
        ticker?.cancel()
        ticker = null
        TubeCaptions.close()
        session?.release()
        session = null
        exo?.release()
        exo = null
        video = null
        streams = null
        adverts = emptyList()
        advertsOf = null
        playing = false
        loading = false
        ended = false
        error = null
        notice = null
        sleepUntil = null
        clearRepeatRange()
        looping = false
        fullscreen = false
        locked = false
        app?.let { it.stopService(Intent(it, TubeService::class.java)) }
    }

    /** Asked for by whoever is watching, after the video stopped with an [error]. */
    fun retry() {
        exo?.playWhenReady = true
        renew()
    }

    /** Fetches the video's addresses again and goes on from where it stopped, playing or paused as it was. */
    private fun renew() {
        val video = video ?: return
        val at = positionMs
        renewedAt = SystemClock.elapsedRealtime()
        error = null
        loading = true
        if (local) {
            start(at)
            return
        }
        scope.launch {
            try {
                val fresh = TubeCatalogue.streams(video)
                if (this@TubePlayer.video !== video) return@launch
                streams = fresh
                playlist = false
                start(at)
            } catch (e: TubeException) {
                if (this@TubePlayer.video === video) stop(e.message)
            }
        }
    }

    private fun failed(e: PlaybackException) {
        val refused = generateSequence<Throwable>(e) { it.cause }.any { it is HttpDataSource.InvalidResponseCodeException }
        val undecodable = e.errorCode in PlaybackException.ERROR_CODE_DECODER_INIT_FAILED until PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
        when {
            // The addresses stop working after some hours, and when the device moves to another network.
            refused && SystemClock.elapsedRealtime() - renewedAt > RENEW_MS -> renew()
            refused && !playlist && streams?.hls != null -> {
                playlist = true
                start(positionMs)
            }
            undecodable && !plain -> {
                plain = true
                start(positionMs)
            }
            refused -> stop("YouTube refused to send this video. Try again in a while.")
            undecodable -> stop("This device cannot play the video's format.")
            e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> stop("The connection was lost.")
            else -> stop("The video stopped: ${e.errorCodeName}")
        }
    }

    private fun stop(why: String?) {
        loading = false
        error = why
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val state = player.playbackState
            playing = player.playWhenReady && (state == Player.STATE_READY || state == Player.STATE_BUFFERING)
            ended = state == Player.STATE_ENDED
            // The loop point: seek to the start and play again, which repeat-one would not do here.
            if (ended && looping && !live && player.duration > 0) {
                player.seekTo(0)
                player.play()
            }
            live = player.isCurrentMediaItemLive
            // A sleep timer whose moment passed while paused is spent, not still waiting.
            sleepUntil?.let { until ->
                if (!playing && android.os.SystemClock.elapsedRealtime() >= until) sleepUntil = null
            }
            if (player.duration != C.TIME_UNSET) durationMs = player.duration
            // While fresh addresses are fetched the player stands idle, but the wait is not over.
            if (state != Player.STATE_IDLE) loading = state == Player.STATE_BUFFERING
            if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) || events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                watch(playing)
                if (!playing) {
                    TubeCaptions.interrupt()
                    remember()
                }
            }
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.width > 0 && size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
        }

        // A video that is over sends no more pictures, so a surface it moves to would stay black.
        override fun onSurfaceSizeChanged(width: Int, height: Int) {
            if (ended && !live && width > 0 && durationMs > 0) exo?.seekTo(durationMs)
        }

        override fun onTracksChanged(tracks: Tracks) {
            val known = streams?.pictures?.associateBy { it.id } ?: return
            val playable = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                .flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.mapNotNull { known[group.getTrackFormat(it).id]?.quality } }
            if (playable.isNotEmpty()) qualities = playable.distinct().sortedDescending()
        }

        override fun onPositionDiscontinuity(from: Player.PositionInfo, to: Player.PositionInfo, reason: Int) {
            TubeCaptions.interrupt()
            exo?.let { TubeCaptions.tick(it.currentPosition, speed, aloud = false) } // a paused video shows the line it was moved to
        }

        override fun onPlayerError(error: PlaybackException) = failed(error)
    }

    /** Follows the playback while it runs, for all that depends on where it is. */
    private fun watch(on: Boolean) {
        if (!on) {
            ticker?.cancel()
            ticker = null
        } else if (ticker == null) {
            ticker = scope.launch {
                while (true) {
                    val player = exo ?: break
                    val at = player.currentPosition
                    TubeCaptions.tick(at, speed, aloud = true)
                    player.videoFormat?.let { shown -> shownQuality = streams?.pictures?.firstOrNull { it.id == shown.id }?.quality ?: shown.height }
                    if (skipping) skipAdvert(at)
                    // A–B repeat: round the two chosen points for as long as they are both set.
                    val a = repeatA
                    val b = repeatB
                    if (a != null && b != null && b > a && at >= b - 150) seekTo(a)
                    // The sleep timer: pause when its moment comes, and say so.
                    sleepUntil?.let { until ->
                        if (android.os.SystemClock.elapsedRealtime() >= until) {
                            sleepUntil = null
                            pause()
                            notice = "Sleep timer ended"
                        }
                    }
                    delay(TICK_MS)
                }
            }
        }
    }

    // Each is skipped once, so whoever goes back into it gets to see it.
    private fun skipAdvert(at: Long) {
        val advert = adverts.firstOrNull { at in it } ?: return
        adverts = adverts - setOf(advert)
        seekTo(advert.last)
        if (!hidden && place != TubePlace.MINI) notice = "Skipped an advert"
    }

    /** Keeps the place reached for the next time; the start, once the end is close. */
    private fun remember() {
        val video = video ?: return
        val player = exo ?: return
        if (live) return
        val at = player.currentPosition
        val finished = ended || durationMs > 0 && at > durationMs - NEAR_END_MS
        AudioPositions.put(key(video), if (finished) 0 else at.toInt())
        // The Continue watching row: where this video stands, gone from it once it is over.
        when {
            video.id.startsWith("local/") -> Unit
            finished -> TubeHistory.forget(video.id)
            at > 3_000 -> TubeHistory.touch(video, at)
        }
    }

    private fun key(video: TubeVideo) = if (video.id.startsWith("local/")) video.id else "youtube/${video.id}"

    internal fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("study_tube", Context.MODE_PRIVATE)

    const val SEEK_MS = 10_000L
    private const val WIDE = 16f / 9f
    private const val BACK_BUFFER_MS = 20_000
    private const val TICK_MS = 200L
    private const val NEAR_END_MS = 10_000L

    /** Addresses that fail this soon after they were fetched will not do better for being fetched again. */
    private const val RENEW_MS = 60_000L
    private const val DUCKED = 0.2f
    private const val SESSION = "study-tube"
    private const val KEY_QUALITY = "quality"
    private const val KEY_SOUNDTRACK = "soundtrack"
    private const val KEY_SKIP = "skip_adverts"
}
