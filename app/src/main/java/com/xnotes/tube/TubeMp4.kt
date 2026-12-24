package com.xnotes.tube

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

/**
 * The way yt-dlp takes a video: the best picture and the best sound fetched apart, then joined
 * into one MP4 by FFmpeg itself. The extractor here is this app's own (NewPipe's library, the
 * same job yt-dlp's extractors do) and the join is the real FFmpeg — and if FFmpeg ever will not,
 * Android's own muxer does the same join. The result is one ordinary MP4 at the best quality
 * there is, saved in Downloads/Xnotes where the explorer and every other app can see it.
 */
object TubeMp4 {

    private val scope = MainScope()

    /** How the download is going, in words for the player to show; null when nothing is going on. */
    var status by mutableStateOf<String?>(null)
        private set

    var busy by mutableStateOf(false)
        private set

    /** Whether [streams] hold enough to make an MP4 of this video. */
    fun possible(streams: TubeStreams?): Boolean =
        streams != null && !streams.live && (streams.pictures.isNotEmpty() || streams.whole != null)

    /** Downloads [video] as one MP4, picture and sound together, at the best quality up to 1080p. */
    fun download(context: Context, video: TubeVideo, streams: TubeStreams) {
        if (busy) return
        val app = context.applicationContext
        busy = true
        status = "Preparing the download…"
        scope.launch {
            try {
                run(app, video, streams)
            } catch (e: Exception) {
                status = "The download failed: ${e.message ?: "something went wrong"}"
            } finally {
                busy = false
            }
        }
    }

    private suspend fun run(app: Context, video: TubeVideo, streams: TubeStreams) {
        val dir = com.xnotes.platform.FtpShare.receiveDir()
        val out = unique(dir, "${safeName(video.title)}.mp4")
        // The best picture at or under 1080p: past that a lesson gains little and costs plenty.
        val picture = streams.pictures.filter { it.height in 1..1080 }.maxByOrNull { it.height }
            ?: streams.pictures.maxByOrNull { it.height }
        val sound = streams.sounds.filter { it.codec.startsWith("mp4a") }.maxByOrNull { it.bitrate }
            ?: streams.sounds.maxByOrNull { it.bitrate }

        if (picture == null || sound == null) {
            // Nothing to join: the one file YouTube keeps whole is taken as it is.
            status = "Downloading the video…"
            withContext(Dispatchers.IO) { whole(streams, out) }
            status = "Saved ${out.name} in Downloads/Xnotes"
            return
        }

        val videoPart = File(app.cacheDir, "mp4-part-video")
        val soundPart = File(app.cacheDir, "mp4-part-audio")
        status = "Downloading picture (${picture.height}p)…"
        withContext(Dispatchers.IO) { fetch(picture.url, videoPart) }
        status = "Downloading sound…"
        withContext(Dispatchers.IO) { fetch(sound.url, soundPart) }
        status = "FFmpeg is joining picture and sound…"
        val joined = withContext(Dispatchers.IO) {
            ffmpegJoin(videoPart, soundPart, out) || mediaMuxerJoin(videoPart, soundPart, out)
        }
        videoPart.delete()
        soundPart.delete()
        if (!joined) {
            // Neither would join these two; the whole file YouTube keeps is the next best thing.
            runCatching { out.delete() }
            status = "The parts would not join — saving YouTube's ready-made file instead…"
            withContext(Dispatchers.IO) { whole(streams, out) }
        }
        status = "Saved ${out.name} in Downloads/Xnotes"
    }

    /** The real FFmpeg joining the two parts, stream for stream, into one MP4. */
    private fun ffmpegJoin(video: File, audio: File, out: File): Boolean = runCatching {
        val command = "-y -i \"${video.absolutePath}\" -i \"${audio.absolutePath}\" -c copy -movflags +faststart \"${out.absolutePath}\""
        ReturnCode.isSuccess(FFmpegKit.execute(command).returnCode)
    }.getOrDefault(false)

    /**
     * Android's own join, the same job without FFmpeg: every sample of both files copied into one
     * MP4, interleaved by time. This is what runs if FFmpeg ever will not.
     */
    private fun mediaMuxerJoin(video: File, audio: File, out: File): Boolean {
        runCatching { out.delete() }
        var muxer: MediaMuxer? = null
        val picture = MediaExtractor()
        val sound = MediaExtractor()
        return try {
            picture.setDataSource(video.absolutePath)
            sound.setDataSource(audio.absolutePath)
            muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            fun track(extractor: MediaExtractor, kind: String): Int {
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith(kind)) {
                        extractor.selectTrack(i)
                        return muxer.addTrack(format)
                    }
                }
                return -1
            }
            val videoTrack = track(picture, "video/")
            val audioTrack = track(sound, "audio/")
            if (videoTrack < 0 || audioTrack < 0) return false
            muxer.start()
            val buffer = java.nio.ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            var pictureDone = false
            var soundDone = false
            while (!pictureDone || !soundDone) {
                val atPicture = if (pictureDone) Long.MAX_VALUE else picture.sampleTime
                val atSound = if (soundDone) Long.MAX_VALUE else sound.sampleTime
                val next = if (!pictureDone && atPicture <= atSound) picture to videoTrack else sound to audioTrack
                val extractor = next.first
                info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) {
                    if (extractor === picture) pictureDone = true else soundDone = true
                    continue
                }
                info.presentationTimeUs = extractor.sampleTime
                info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(next.second, buffer, info)
                if (!extractor.advance()) {
                    if (extractor === picture) pictureDone = true else soundDone = true
                }
            }
            muxer.stop()
            true
        } catch (e: Exception) {
            runCatching { out.delete() }
            false
        } finally {
            runCatching { picture.release() }
            runCatching { sound.release() }
            runCatching { muxer?.release() }
        }
    }

    private fun whole(streams: TubeStreams, out: File) {
        val url = streams.whole ?: throw TubeException("This video has no file to download.")
        fetch(url, out)
    }

    /** Fetches [url] into [to], as Study Tube fetches everything: with its own user agent. */
    private fun fetch(url: String, to: File) {
        val conn = URL(url).openConnection()
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("User-Agent", TubeDownloader.USER_AGENT)
        conn.getInputStream().use { source -> to.outputStream().use { source.copyTo(it) } }
    }

    private fun unique(dir: File, name: String): File {
        var candidate = File(dir, name)
        val stem = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, if (ext.isEmpty()) "$stem ($i)" else "$stem ($i).$ext")
            i++
        }
        return candidate
    }

    /** A file name every storage accepts, kept short enough for any of them. */
    private fun safeName(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|]"), " ").replace(Regex("\\\\s+"), " ").trim().take(80).ifBlank { "video" }
}
