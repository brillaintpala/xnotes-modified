package com.xnotes.tube

import org.json.JSONObject

/** A line of captions, on screen from [startMs] until [endMs]. */
data class Cue(val startMs: Long, val endMs: Long, val text: String)

/** Reads YouTube's caption files and prepares them to be shown, translated and read out. */
internal object CaptionFile {

    /** Automatic captions are joined into lines up to this long. */
    private const val LINE_CHARS = 90

    /** A silence this long ends a line. */
    private const val PAUSE_MS = 700L

    private const val DEFAULT_MS = 3000L
    private val SPACE = Regex("\\s+")
    private val NUMBERED = Regex("""^\s*(\d+)\s*[.):\-]\s*(.*)$""")

    /**
     * The captions that follow what is said in a video: the ones written in the language spoken, or
     * else the automatic ones, which are in it as well.
     */
    fun original(tracks: List<CaptionTrack>): CaptionTrack {
        val heard = tracks.firstOrNull { it.auto }
        val written = tracks.filterNot { it.auto }
        return written.firstOrNull { heard != null && it.language.substringBefore('-') == heard.language.substringBefore('-') }
            ?: heard ?: written.firstOrNull { it.language.startsWith("en") } ?: tracks.first()
    }

    /** The lines in a "json3" caption file, in order and never two at once. */
    fun parse(json: String): List<Cue> {
        val events = JSONObject(json).optJSONArray("events") ?: return emptyList()
        val lines = ArrayList<Cue>(events.length())
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            val pieces = event.optJSONArray("segs") ?: continue // an event without text only places the window
            val text = buildString {
                for (j in 0 until pieces.length()) append(pieces.optJSONObject(j)?.optString("utf8").orEmpty())
            }.replace(SPACE, " ").trim()
            if (text.isEmpty()) continue
            val start = event.optLong("tStartMs")
            lines += Cue(start, start + event.optLong("dDurationMs", DEFAULT_MS), text)
        }
        lines.sortBy { it.startMs }
        // An automatic line stays up while the next is spoken under it; here the next one takes its place.
        return lines.mapIndexed { i, cue ->
            val next = lines.getOrNull(i + 1)
            if (next != null && next.startMs in cue.startMs + 1 until cue.endMs) cue.copy(endMs = next.startMs) else cue
        }
    }

    /**
     * Automatic captions come a few words at a time, too little to translate or read out well. This
     * joins them into fuller lines, breaking where the speaker pauses or a sentence ends.
     */
    fun join(cues: List<Cue>): List<Cue> {
        val out = ArrayList<Cue>()
        for (cue in cues) {
            val last = out.lastOrNull()
            val joins = last != null && cue.startMs - last.endMs < PAUSE_MS &&
                last.text.length + cue.text.length < LINE_CHARS && last.text.last() !in ".?!।"
            if (joins) out[out.lastIndex] = Cue(last!!.startMs, cue.endMs, "${last.text} ${cue.text}") else out += cue
        }
        return out
    }

    /** The place in [cues] of the line on screen at [ms], or -1 between lines. */
    fun at(cues: List<Cue>, ms: Long): Int {
        var low = 0
        var high = cues.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].startMs <= ms) low = mid + 1 else high = mid - 1
        }
        return if (high >= 0 && ms < cues[high].endMs) high else -1
    }

    /** [lines] numbered from 1, as a model is asked to translate them. */
    fun numbered(lines: List<String>): String = lines.withIndex().joinToString("\n") { (i, line) -> "${i + 1}. $line" }

    /** A model's [answer] to [numbered] put back in place: what it gave for each of [count] lines, or null where it left one out. */
    fun answers(answer: String, count: Int): List<String?> {
        val found = arrayOfNulls<String>(count)
        for (line in answer.lineSequence()) {
            val (number, text) = NUMBERED.find(line)?.destructured ?: continue
            val i = (number.toIntOrNull() ?: continue) - 1
            if (i in found.indices && found[i] == null && text.isNotBlank()) found[i] = text.trim()
        }
        return found.toList()
    }
}
