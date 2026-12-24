package com.xnotes.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.provider.Settings
import android.view.SurfaceView
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.PopupProperties
import com.xnotes.tube.CaptionLanguage
import com.xnotes.tube.TubeCaptions
import com.xnotes.tube.TubeDownloads
import com.xnotes.tube.TubeMp4
import com.xnotes.tube.TubeFit
import com.xnotes.tube.TubePlace
import com.xnotes.tube.TubePlayer
import com.xnotes.tube.TubeStreams
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private val PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
private const val HOLD_SPEED = 2f
private const val CONTROLS_MS = 3500L
private const val POSITION_MS = 250L

/** Narrower than this the top row has room for the title and Full only, and the other pills move to the row below. */
private val ROOMY_WIDTH = 560.dp

/** Half a player this high has room for half the play button above the pills and the slider. */
private val ROOMY_HALF = 155.dp

/** The brightness dragged to, kept from one player to the next; the device's own until then. */
private var brightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

/**
 * Where the small window was dragged to: how far across and down the room it has to move in. It
 * starts at the right, above the button that makes a new note.
 */
private var windowAcross by mutableFloatStateOf(1f)
private var windowDown by mutableFloatStateOf(0.6f)

/** Something shown over the picture for a moment: [level] draws a bar with it. */
private class Hud(val text: String, val level: Float? = null)

private enum class PlayerMenu { SPEED, QUALITY, CAPTIONS, SOUNDTRACK, DOWNLOAD, SLEEP }

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

private fun Activity.dim(level: Float) {
    window.attributes = window.attributes.apply { screenBrightness = level }
}

/** How bright the screen is now, from 0 to 1. */
private fun Activity.lit(): Float =
    if (brightness >= 0f) brightness
    else (Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(0f, 1f)

private fun formatDuration(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, mins, secs)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", mins, secs)
    }
}

/**
 * The video wherever Study Tube itself does not show it: over the whole screen, or in a small window
 * that floats beside whatever is open, so a lecture and the notes on it are on screen together.
 */
@Composable
internal fun StudyTubeOverlay(editor: Editor) {
    val covered = editor.homeCovered
    SideEffect { TubePlayer.paneCovered = covered }
    if (TubePlayer.video == null) return
    when (TubePlayer.place) {
        TubePlace.FULL -> StudyTubePlayer(fullscreen = true)
        TubePlace.MINI -> TubeWindow()
        TubePlace.PANE -> Unit
    }
}

/** The picture. A texture in every place: a surface of its own could end up behind the note's, and one kind of output wherever the picture goes means moving it never swaps renderers under a running codec. */
@Composable
private fun TubePicture(modifier: Modifier) {
    val awake = TubePlayer.playing
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val view: android.view.View = TextureView(context)
            view.also(TubePlayer::attach)
        },
        update = { it.keepScreenOn = awake },
        onRelease = TubePlayer::detach,
    )
}

/** Study Tube's player, in its pane or over the whole screen. */
@Composable
internal fun StudyTubePlayer(fullscreen: Boolean) {
    val video = TubePlayer.video ?: return
    val context = LocalContext.current
    val activity = remember(context) { context.activity() }
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val loudest = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    val playing = TubePlayer.playing
    val locked = TubePlayer.locked
    var showControls by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf<PlayerMenu?>(null) }
    var positionMs by remember { mutableLongStateOf(TubePlayer.positionMs) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    var hud by remember { mutableStateOf<Hud?>(null) }

    /** Back to the lists, with the video in the small window; one that is over or broken just closes. */
    fun leave() {
        TubePlayer.locked = false
        TubePlayer.fullscreen = false
        if (TubePlayer.ended || TubePlayer.error != null) TubePlayer.close() else TubePlayer.minimized = true
    }

    BackHandler {
        when {
            menu != null -> menu = null
            locked -> TubePlayer.locked = false
            fullscreen -> TubePlayer.fullscreen = false
            else -> leave()
        }
    }

    if (fullscreen && activity != null) {
        val upright = TubePlayer.ratio < 1f
        DisposableEffect(activity, upright) {
            val before = activity.requestedOrientation
            activity.requestedOrientation = if (upright) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose { activity.requestedOrientation = before }
        }
    }
    DisposableEffect(activity) {
        if (brightness >= 0f) activity?.dim(brightness)
        onDispose {
            activity?.dim(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
            TubePlayer.hold(null)
        }
    }

    LaunchedEffect(showControls, playing, locked, menu, scrubMs == null) {
        if (showControls && playing && !locked && menu == null && scrubMs == null) {
            delay(CONTROLS_MS)
            showControls = false
        }
    }
    LaunchedEffect(TubePlayer.ended, TubePlayer.error) {
        if (TubePlayer.ended || TubePlayer.error != null) showControls = true
    }
    LaunchedEffect(showControls) {
        while (showControls) {
            positionMs = TubePlayer.positionMs
            delay(POSITION_MS)
        }
    }
    LaunchedEffect(hud) {
        if (hud != null) {
            delay(900)
            hud = null
        }
    }
    LaunchedEffect(TubePlayer.notice) {
        TubePlayer.notice?.let {
            hud = Hud(it)
            TubePlayer.notice = null
        }
    }

    fun seekBy(deltaMs: Long) {
        TubePlayer.seekBy(deltaMs)
        positionMs = TubePlayer.positionMs
        hud = Hud(if (deltaMs > 0) "+${deltaMs / 1000}s" else "${deltaMs / 1000}s")
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .then(if (fullscreen) Modifier else Modifier.clip(RoundedCornerShape(12.dp)))
            .background(Color.Black)
            .clipToBounds()
            .pointerInput(locked) {
                if (locked) {
                    detectTapGestures { } // held, so a tap does not reach what is under the player
                    return@pointerInput
                }
                var held = false
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = { at -> seekBy(if (at.x < size.width / 2f) -TubePlayer.SEEK_MS else TubePlayer.SEEK_MS) },
                    onLongPress = {
                        if (TubePlayer.playing) {
                            held = true
                            TubePlayer.hold(HOLD_SPEED)
                            hud = Hud("${HOLD_SPEED}x while held")
                        }
                    },
                    onPress = {
                        tryAwaitRelease()
                        if (held) {
                            held = false
                            TubePlayer.hold(null)
                        }
                    },
                )
            }
            .pointerInput(locked, activity) {
                if (locked) return@pointerInput
                var left = false
                var level = 0f
                detectVerticalDragGestures(
                    onDragStart = { at ->
                        left = at.x < size.width / 2f
                        level = if (left) activity?.lit() ?: 0.5f else audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / loudest
                    },
                ) { change, amount ->
                    change.consume()
                    // Followed as a fraction, so a slow drag adds up instead of being rounded away step by step.
                    level = (level - amount / size.height.coerceAtLeast(1)).coerceIn(if (left) 0.02f else 0f, 1f)
                    if (left) {
                        brightness = level
                        activity?.dim(level)
                    } else {
                        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * loudest).roundToInt(), 0) }
                    }
                    hud = Hud("${if (left) "Brightness" else "Volume"} ${(level * 100).roundToInt()}%", level)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val roomy = maxWidth >= ROOMY_WIDTH
        // On a phone held sideways the pills would cover the play button's lower edge.
        val lift = (ROOMY_HALF - maxHeight / 2).coerceIn(0.dp, 40.dp)
        val ratio = TubePlayer.ratio.coerceIn(0.4f, 3.0f)
        val picture = when (TubePlayer.fit) {
            TubeFit.FIT -> min(maxWidth, maxHeight * ratio).let { Modifier.requiredSize(it, it / ratio) }
            TubeFit.FILL -> Modifier.fillMaxSize()
            TubeFit.ZOOM -> max(maxWidth, maxHeight * ratio).let { Modifier.requiredSize(it, it / ratio) }
        }
        TubePicture(picture)

        if (TubeCaptions.line.isNotEmpty()) {
            Text(
                text = TubeCaptions.line,
                color = Color.White,
                fontSize = if (fullscreen) 19.sp else 15.sp,
                lineHeight = if (fullscreen) 27.sp else 21.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 20.dp, end = 20.dp, bottom = if (showControls && !locked) 128.dp else 18.dp)
                    .widthIn(max = 720.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xB3000000))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        TubePlayer.error?.let { err ->
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xCC000000))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(err, color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = ::leave, colors = ButtonDefaults.buttonColors(containerColor = Color(0x66FFFFFF))) { Text("Back", color = Color.White) }
                    Button(onClick = TubePlayer::retry, colors = ButtonDefaults.buttonColors(containerColor = NEWPIPE_RED)) { Text("Try again", color = Color.White) }
                }
            }
        }

        if (locked) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(if (fullscreen) WindowInsets.displayCutout else WindowInsets(0, 0, 0, 0))
                    .padding(14.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xAA000000))
                    .clickable {
                        TubePlayer.locked = false
                        showControls = true
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text("Unlock", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        AnimatedVisibility(
            visible = showControls && !locked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xBB000000), Color(0x33000000), Color(0xCC000000)),
                        ),
                    )
                    .windowInsetsPadding(if (fullscreen) WindowInsets.displayCutout else WindowInsets(0, 0, 0, 0)),
            ) {
                val playback: @Composable () -> Unit = {
                    Box {
                        StudyPill("${TubePlayer.speed}x") { menu = PlayerMenu.SPEED }
                        PillMenu(menu == PlayerMenu.SPEED, fullscreen, onClose = { menu = null }) {
                            PLAYBACK_SPEEDS.forEach { spd ->
                                PillChoice("${spd}x", spd == TubePlayer.speed) {
                                    TubePlayer.setPlaybackSpeed(spd)
                                    menu = null
                                }
                            }
                        }
                    }
                    StudyPill(TubePlayer.fit.label) {
                        val all = TubeFit.entries
                        TubePlayer.fit = all[(TubePlayer.fit.ordinal + 1) % all.size]
                    }
                    StudyPill(if (TubePlayer.looping) "Loop: On" else "Loop") { TubePlayer.setLoop(!TubePlayer.looping) }
                    StudyPill(
                        when {
                            TubePlayer.repeatB != null -> "A–B: On"
                            TubePlayer.repeatA != null -> "A set…"
                            else -> "A–B"
                        },
                    ) { TubePlayer.markRepeatPoint() }
                    if (!TubePlayer.local) {
                        Box {
                            StudyPill("Download") { menu = PlayerMenu.DOWNLOAD }
                            PillMenu(menu == PlayerMenu.DOWNLOAD, fullscreen, onClose = { menu = null }) {
                                val streams = TubePlayer.currentStreams
                                val video = TubePlayer.video
                                if (video != null && streams != null) {
                                    if (TubeMp4.possible(streams)) {
                                        PillChoice(if (TubeMp4.busy) "MP4: downloading…" else "MP4 · best quality", false) {
                                            if (!TubeMp4.busy) {
                                                TubeMp4.download(context, video, streams)
                                                TubePlayer.notice = "Downloading an MP4…"
                                            }
                                            menu = null
                                        }
                                    }
                                    if (TubeDownloads.videoPossible(streams)) {
                                        PillChoice("Video file", false) {
                                            TubeDownloads.downloadVideo(context, video, streams)
                                            TubePlayer.notice = "Downloading the video…"
                                            menu = null
                                        }
                                    }
                                    if (TubeDownloads.audioPossible(streams)) {
                                        PillChoice("Soundtrack (m4a)", false) {
                                            TubeDownloads.downloadAudio(context, video, streams)
                                            TubePlayer.notice = "Downloading the soundtrack…"
                                            menu = null
                                        }
                                    }
                                    if (!TubeMp4.possible(streams) && !TubeDownloads.videoPossible(streams) && !TubeDownloads.audioPossible(streams)) {
                                        PillChoice("Nothing of this video can be downloaded", false) { menu = null }
                                    }
                                }
                            }
                        }
                    }
                    Box {
                        StudyPill(
                            TubePlayer.sleepUntil?.let { until ->
                                val left = ((until - android.os.SystemClock.elapsedRealtime()) / 60_000L).toInt() + 1
                                if (left > 0) "Sleep: ${left}m" else "Sleep"
                            } ?: "Sleep",
                        ) { menu = PlayerMenu.SLEEP }
                        PillMenu(menu == PlayerMenu.SLEEP, fullscreen, onClose = { menu = null }) {
                            listOf(15, 30, 45, 60).forEach { minutes ->
                                PillChoice("$minutes minutes", false) {
                                    TubePlayer.setSleep(minutes)
                                    TubePlayer.notice = "Pausing in $minutes minutes"
                                    menu = null
                                }
                            }
                            PillChoice("Off", false) {
                                TubePlayer.setSleep(null)
                                menu = null
                            }
                        }
                    }
                    StudyPill("Lock") {
                        TubePlayer.locked = true
                        showControls = false
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StudyPill("←", ::leave)
                    Text(
                        text = video.title,
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 2.dp),
                    )
                    if (roomy) playback()
                    StudyPill(if (fullscreen) "Exit Full" else "Full") { TubePlayer.fullscreen = !fullscreen }
                }

                Row(
                    modifier = Modifier.align(Alignment.Center).offset(y = -lift),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (TubePlayer.error == null) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(Color(0x88000000))
                                .clickable { seekBy(-TubePlayer.SEEK_MS) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("-10s", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(NEWPIPE_RED)
                                .clickable { TubePlayer.toggle() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(if (playing) "❚❚" else "▶", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(Color(0x88000000))
                                .clickable { seekBy(TubePlayer.SEEK_MS) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("+10s", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (TubeCaptions.note.isNotEmpty()) {
                        Text(TubeCaptions.note, color = Color.White.copy(alpha = 0.85f), fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                    }
                    TubeMp4.status?.let { how ->
                        Text(how, color = Color.White.copy(alpha = 0.85f), fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!roomy) playback()
                        LessonPills(menu, fullscreen, onMenu = { menu = it })
                    }
                    val length = TubePlayer.durationMs
                    if (TubePlayer.live) {
                        Text("LIVE", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                    } else {
                        val at = (scrubMs ?: positionMs).coerceIn(0L, length.coerceAtLeast(1L))
                        Slider(
                            value = at.toFloat(),
                            onValueChange = { scrubMs = it.toLong() },
                            onValueChangeFinished = {
                                scrubMs?.let {
                                    TubePlayer.seekTo(it)
                                    positionMs = it
                                }
                                scrubMs = null
                            },
                            valueRange = 0f..length.coerceAtLeast(1L).toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = NEWPIPE_RED,
                                activeTrackColor = NEWPIPE_RED,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                            ),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatDuration(at), color = Color.White, fontSize = 12.sp)
                            Text(formatDuration(length), color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (TubePlayer.loading && TubePlayer.error == null) CircularProgressIndicator(color = NEWPIPE_RED, modifier = Modifier.offset(y = -lift).size(76.dp))

        AnimatedVisibility(visible = hud != null, enter = fadeIn(), exit = fadeOut()) {
            HudCard(hud)
        }
    }
}

/** The choices RVX and NewPipe keep in their players' menus: quality, captions, the dubbing voice and what to skip. */
@Composable
private fun LessonPills(menu: PlayerMenu?, fullscreen: Boolean, onMenu: (PlayerMenu?) -> Unit) {
    val quality = TubePlayer.quality
    if (TubePlayer.qualities.size > 1) {
        Box {
            val shown = TubePlayer.shownQuality
            StudyPill(if (quality != TubeStreams.AUTO) "${quality}p" else if (shown > 0) "Auto · ${shown}p" else "Auto") { onMenu(PlayerMenu.QUALITY) }
            PillMenu(menu == PlayerMenu.QUALITY, fullscreen, onClose = { onMenu(null) }) {
                (listOf(TubeStreams.AUTO) + TubePlayer.qualities).forEach { q ->
                    PillChoice(if (q == TubeStreams.AUTO) "Auto" else "${q}p", q == quality) {
                        TubePlayer.pickQuality(q)
                        onMenu(null)
                    }
                }
            }
        }
    }
    Box {
        StudyPill("Sub: ${TubeCaptions.language.label}") { onMenu(PlayerMenu.CAPTIONS) }
        PillMenu(menu == PlayerMenu.CAPTIONS, fullscreen, onClose = { onMenu(null) }) {
            CaptionLanguage.entries.forEach { language ->
                PillChoice(language.label, language == TubeCaptions.language) {
                    TubeCaptions.pick(language)
                    onMenu(null)
                }
            }
        }
    }
    StudyPill(if (TubeCaptions.dub) "Dub: ON" else "Dub: OFF") { TubeCaptions.setDubbed(!TubeCaptions.dub) }
    if (TubePlayer.soundtracks.isNotEmpty()) {
        Box {
            val current = TubePlayer.soundtracks.firstOrNull { it.language == TubePlayer.soundtrack } ?: TubePlayer.soundtracks.first()
            StudyPill("Audio: ${current.label}") { onMenu(PlayerMenu.SOUNDTRACK) }
            PillMenu(menu == PlayerMenu.SOUNDTRACK, fullscreen, onClose = { onMenu(null) }) {
                TubePlayer.soundtracks.forEach { track ->
                    PillChoice(track.label.ifEmpty { track.language }, track === current) {
                        TubePlayer.pickSoundtrack(track.language)
                        onMenu(null)
                    }
                }
            }
        }
    }
    StudyPill(if (TubePlayer.skipping) "Adverts: Skip" else "Adverts: Play") { TubePlayer.setSkipAdverts(!TubePlayer.skipping) }
}

@Composable
private fun PillMenu(open: Boolean, fullscreen: Boolean, onClose: () -> Unit, choices: @Composable () -> Unit) {
    // A menu that took the focus would bring the system bars back over a video that fills the screen.
    DropdownMenu(expanded = open, onDismissRequest = onClose, properties = PopupProperties(focusable = !fullscreen)) { choices() }
}

@Composable
private fun PillChoice(label: String, chosen: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, onClick = onClick, selected = chosen)
}

@Composable
private fun StudyPill(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x88000000))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun HudCard(hud: Hud?) {
    // The card fades out with its words still on it.
    var last by remember { mutableStateOf(hud) }
    if (hud != null) last = hud
    val shown = last ?: return
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(if (shown.level == null) 20.dp else 14.dp))
            .background(Color(0xAA000000))
            .padding(horizontal = if (shown.level == null) 20.dp else 18.dp, vertical = if (shown.level == null) 10.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = shown.text,
            color = Color.White,
            fontSize = if (shown.level == null) 18.sp else 14.sp,
            fontWeight = if (shown.level == null) FontWeight.Bold else FontWeight.SemiBold,
        )
        if (shown.level != null) {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.25f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(shown.level.coerceIn(0f, 1f))
                        .background(NEWPIPE_RED),
                )
            }
        }
    }
}

/** The small window: drag it anywhere, tap the picture to enlarge it. It stays where it was put, also when the screen turns. */
@Composable
private fun TubeWindow() {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(12.dp)
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(10.dp)) {
        val ratio = TubePlayer.ratio.coerceIn(0.56f, 2.4f)
        val width = (maxWidth * 0.4f).coerceIn(190.dp, 300.dp) * (if (ratio < 1f) 0.6f else 1f)
        var cardWidth by remember { mutableIntStateOf(0) }
        var cardHeight by remember { mutableIntStateOf(0) }
        val across = (constraints.maxWidth - cardWidth).coerceAtLeast(0)
        val down = (constraints.maxHeight - cardHeight).coerceAtLeast(0)
        Column(
            Modifier
                .offset { IntOffset((windowAcross * across).roundToInt(), (windowDown * down).roundToInt()) }
                .width(width)
                .onSizeChanged {
                    cardWidth = it.width
                    cardHeight = it.height
                }
                .shadow(8.dp, shape)
                .background(palette.menuBg.toComposeColor(), shape)
                .border(1.dp, palette.border.toComposeColor(), shape)
                .clip(shape)
                .pointerInput(across, down) {
                    detectDragGestures { change, by ->
                        change.consume()
                        if (across > 0) windowAcross = (windowAcross + by.x / across).coerceIn(0f, 1f)
                        if (down > 0) windowDown = (windowDown + by.y / down).coerceIn(0f, 1f)
                    }
                },
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(ratio).background(Color.Black).clickable(onClickLabel = "Enlarge") { TubePlayer.enlarge() },
                contentAlignment = Alignment.Center,
            ) {
                TubePicture(Modifier.fillMaxSize())
                if (TubePlayer.error != null) Text("Tap to see what went wrong", color = Color.White, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(8.dp))
                else if (TubePlayer.loading) CircularProgressIndicator(Modifier.size(26.dp), color = NEWPIPE_RED, strokeWidth = 3.dp)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                WindowButton(if (TubePlayer.playing) XnotesIcons.pause else XnotesIcons.play, if (TubePlayer.playing) "Pause" else "Play") { TubePlayer.toggle() }
                Text(
                    text = TubePlayer.video?.title.orEmpty(),
                    color = palette.text.toComposeColor(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                WindowButton(XnotesIcons.fullscreen, "Full screen") { TubePlayer.fullscreen = true }
                WindowButton(XnotesIcons.close, "Close the video") { TubePlayer.close() }
            }
        }
    }
}

@Composable
private fun WindowButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = LocalPalette.current.text.toComposeColor(), modifier = Modifier.size(17.dp))
    }
}
