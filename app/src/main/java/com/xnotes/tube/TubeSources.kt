@file:OptIn(UnstableApi::class)

package com.xnotes.tube

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.AdaptationSet
import androidx.media3.exoplayer.dash.manifest.BaseUrl
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.Period
import androidx.media3.exoplayer.dash.manifest.RangedUri
import androidx.media3.exoplayer.dash.manifest.Representation
import androidx.media3.exoplayer.dash.manifest.SegmentBase
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.atomic.AtomicInteger

/** Turns a video's streams into something ExoPlayer can play, fetched as YouTube expects its own apps to. */
internal object TubeSources {

    /** Counts the requests for media, as YouTube's players do. */
    private val requests = AtomicInteger()

    /** The body YouTube's players send with a request that says all it has to in its address. */
    private val EMPTY_BODY = byteArrayOf(0x78, 0)

    /**
     * What to play [video] from. The separate files are preferred: they come in every size, and only
     * the sound is fetched when the picture is not on screen. [playlist] passes them over.
     */
    fun of(context: android.content.Context, video: TubeVideo, streams: TubeStreams, playlist: Boolean): MediaSource {
        val item = MediaItem.Builder()
            .setMediaId(video.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(video.title)
                    .setArtist(video.channel)
                    .setArtworkUri(video.thumbnail?.let(Uri::parse))
                    .build(),
            )
        return when {
            streams.split && !playlist -> DashMediaSource.Factory(files(ranged = true)).createMediaSource(manifest(streams), item.setUri(video.url).build())
            streams.hls != null -> HlsMediaSource.Factory(DefaultHttpDataSource.Factory().setUserAgent(TubeDownloader.USER_AGENT))
                .createMediaSource(item.setUri(streams.hls).setMimeType(MimeTypes.APPLICATION_M3U8).build())
            else -> {
                // A file on this device is read by the source that reads files; the one above only
                // speaks http, and would leave every local video unplayable.
                val whole = requireNotNull(streams.whole) { "This video has no file this player can open." }
                val factory = if (whole.startsWith("http")) files(ranged = false) else androidx.media3.datasource.DefaultDataSource.Factory(context)
                ProgressiveMediaSource.Factory(factory).createMediaSource(item.setUri(whole).build())
            }
        }
    }

    /**
     * Fetches a video's files the way NewPipe's player does. [ranged] asks for a part of a file in its
     * address, as YouTube's own players do for the segments of a DASH presentation.
     */
    private fun files(ranged: Boolean): DataSource.Factory =
        ResolvingDataSource.Factory(DefaultHttpDataSource.Factory()) { request(it, ranged) }

    private fun request(spec: DataSpec, ranged: Boolean): DataSpec {
        val url = spec.uri.toString()
        // A file on this device is fetched as it is: no request numbers, no ranges, no POST body.
        if (!url.startsWith("http")) return spec
        val agent = if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) YoutubeParsingHelper.getVisionOsUserAgent(null) else TubeDownloader.USER_AGENT
        val numbered = "$url&rn=${requests.getAndIncrement()}"
        val out = spec.buildUpon()
            .setUri(numbered)
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(EMPTY_BODY)
            .setHttpRequestHeaders(spec.httpRequestHeaders + mapOf("User-Agent" to agent, "TE" to "trailers"))
        val open = spec.length == C.LENGTH_UNSET.toLong()
        if (!ranged || (open && spec.position == 0L)) return out.build()
        val end = if (open) "" else (spec.position + spec.length - 1).toString()
        // The answer holds that part and nothing else, so the player reads it from its first byte.
        return out.setUri("$numbered&range=${spec.position}-$end")
            .setUriPositionOffset(spec.position)
            .setPosition(0)
            .setLength(C.LENGTH_UNSET.toLong())
            .build()
    }

    /**
     * The files as one DASH presentation, so the player can move between sizes as the connection
     * changes, from the index each file has of its own segments.
     */
    private fun manifest(streams: TubeStreams): DashManifest {
        val pictures = streams.pictures.groupBy { MimeTypes.getMediaMimeType(it.codec) }.filterKeys { it != null }
            .map { (_, sizes) -> tracks(C.TRACK_TYPE_VIDEO, sizes.map { representation(it) }) }
        val sounds = streams.sounds.map { tracks(C.TRACK_TYPE_AUDIO, listOf(representation(it))) }
        return DashManifest(
            C.TIME_UNSET, streams.durationMs, C.TIME_UNSET, false, C.TIME_UNSET, C.TIME_UNSET, C.TIME_UNSET, C.TIME_UNSET,
            null, null, null, null, listOf(Period(null, 0, pictures + sounds)),
        )
    }

    private fun tracks(type: Int, files: List<Representation>) =
        AdaptationSet(AdaptationSet.ID_UNSET, type, files, emptyList(), emptyList(), emptyList())

    private fun representation(r: Rendition): Representation {
        val format = Format.Builder()
            .setId(r.id)
            .setContainerMimeType(r.mime)
            .setSampleMimeType(MimeTypes.getMediaMimeType(r.codec))
            .setCodecs(r.codec)
            .setPeakBitrate(r.bitrate)
        if (r.height > 0) {
            format.setWidth(r.width).setHeight(r.height)
            if (r.fps > 0) format.setFrameRate(r.fps.toFloat())
        } else {
            format.setLanguage(r.language.ifEmpty { null }).setLabel(r.label.ifEmpty { null }).setRoleFlags(
                when (r.voice) {
                    Voice.ORIGINAL -> C.ROLE_FLAG_MAIN
                    Voice.DUBBED -> C.ROLE_FLAG_DUB
                    Voice.DESCRIPTIVE -> C.ROLE_FLAG_DESCRIBES_VIDEO
                    Voice.OTHER -> C.ROLE_FLAG_ALTERNATE
                },
            )
        }
        val segments = SegmentBase.SingleSegmentBase(bytes(r.header), 1, 0, r.index.first.toLong(), r.index.last - r.index.first + 1L)
        return Representation.newInstance(Representation.REVISION_ID_DEFAULT, format.build(), listOf(BaseUrl(r.url)), segments)
    }

    private fun bytes(range: IntRange) = RangedUri(null, range.first.toLong(), range.last - range.first + 1L)
}
