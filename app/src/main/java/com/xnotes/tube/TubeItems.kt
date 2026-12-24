package com.xnotes.tube

import java.util.Locale

/** A row of Study Tube's lists: a video to watch, or a channel or playlist to open. */
sealed interface TubeItem {
    val url: String
    val title: String

    /** The line under the title. */
    val detail: String
    val thumbnail: String?
}

data class TubeVideo(
    val id: String,
    override val url: String,
    override val title: String,
    val channel: String,
    /** How long it runs; 0 when it is live or YouTube does not say. */
    val seconds: Long,
    val live: Boolean,
    override val detail: String,
    override val thumbnail: String?,
) : TubeItem

data class TubeList(
    override val url: String,
    override val title: String,
    /** Whether this is a channel, whose videos are listed, rather than a playlist. */
    val channel: Boolean,
    override val detail: String,
    override val thumbnail: String?,
) : TubeItem

/** How Study Tube writes counts and times. */
internal object TubeText {

    /** 1234567 as "1.2M", shortened the way YouTube shortens its counts: cut off, never rounded up. */
    fun count(n: Long): String = when {
        n < 1_000 -> n.toString()
        n < 1_000_000 -> shorten(n, 1_000) + "K"
        n < 1_000_000_000 -> shorten(n, 1_000_000) + "M"
        else -> shorten(n, 1_000_000_000) + "B"
    }

    private fun shorten(n: Long, unit: Long): String {
        val tenths = n * 10 / unit
        return if (tenths < 100 && tenths % 10 != 0L) "${tenths / 10}.${tenths % 10}" else (tenths / 10).toString()
    }

    /** A running time, as 5:07 or 1:02:33. */
    fun clock(seconds: Long): String {
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    /** The parts that say something, with a dot between them. */
    fun line(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" • ")
}
