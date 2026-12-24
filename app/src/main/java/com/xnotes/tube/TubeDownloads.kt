package com.xnotes.tube

import android.content.Context
import com.xnotes.platform.BackgroundDownloadManager

/**
 * Downloads of Study Tube's videos, through the same downloader as everything else in the app:
 * the file lands in the Downloads tab of the secret menu and in the built-in file explorer like any
 * other. YouTube keeps only one file with picture and sound together, so that is what a video
 * download takes; the soundtrack is offered on its own besides.
 */
object TubeDownloads {

    /** Whether [streams] carry the one whole file, picture and sound together. */
    fun videoPossible(streams: TubeStreams?): Boolean = streams?.whole != null

    /** Whether [streams] carry a soundtrack alone. */
    fun audioPossible(streams: TubeStreams?): Boolean = streams?.sounds?.isNotEmpty() == true

    /** Downloads [video] as the file with picture and sound, named after the video. */
    fun downloadVideo(context: Context, video: TubeVideo, streams: TubeStreams) {
        val url = streams.whole ?: return
        BackgroundDownloadManager.enqueueUrl(
            context = context,
            url = url,
            suggestedFileName = "${safeName(video.title)}.mp4",
            userAgent = TubeDownloader.USER_AGENT,
            mimeType = "video/mp4",
        )
    }

    /** Downloads the best soundtrack alone, named after the video. */
    fun downloadAudio(context: Context, video: TubeVideo, streams: TubeStreams) {
        val best = streams.sounds.maxByOrNull { it.bitrate } ?: return
        BackgroundDownloadManager.enqueueUrl(
            context = context,
            url = best.url,
            suggestedFileName = "${safeName(video.title)}.m4a",
            userAgent = TubeDownloader.USER_AGENT,
            mimeType = "audio/mp4",
        )
    }

    /** A file name every storage accepts, kept short enough for any of them. */
    private fun safeName(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|]"), " ").replace(Regex("\\\\s+"), " ").trim().take(80).ifBlank { "video" }
}
