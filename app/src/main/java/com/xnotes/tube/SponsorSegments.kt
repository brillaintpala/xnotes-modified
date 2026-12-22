package com.xnotes.tube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * The adverts spoken inside videos, as SponsorBlock's users have marked them, which
 * YouTube-ReVanced-Extended skips too. Only the first four characters of the video's hash are sent,
 * so SponsorBlock cannot tell which video is being watched.
 */
internal object SponsorSegments {

    private const val API = "https://sponsor.ajay.app/api/skipSegments/"
    private val CATEGORIES = listOf("sponsor", "selfpromo", "interaction")

    /** The stretches of the video [id] to skip, in milliseconds; none when it has none or they cannot be fetched. */
    suspend fun of(id: String): List<LongRange> = withContext(Dispatchers.IO) {
        runCatching {
            val categories = CATEGORIES.joinToString(",", "[", "]") { "\"$it\"" }
            val answer = TubeDownloader.get("$API${hash(id).take(4)}?categories=${URLEncoder.encode(categories, "UTF-8")}")
            if (answer.responseCode() == 200) parse(answer.responseBody(), id) else emptyList()
        }.getOrDefault(emptyList())
    }

    /** Picks [id]'s stretches out of an answer that covers every video whose hash starts alike. */
    fun parse(json: String, id: String): List<LongRange> {
        val videos = JSONArray(json)
        val mine = (0 until videos.length()).mapNotNull { videos.optJSONObject(it) }.firstOrNull { it.optString("videoID") == id } ?: return emptyList()
        val marks = mine.optJSONArray("segments") ?: return emptyList()
        val found = (0 until marks.length()).mapNotNull { marks.optJSONObject(it) }
            .filter { it.optString("actionType", "skip") == "skip" }
            .mapNotNull { mark ->
                val span = mark.optJSONArray("segment")
                val from = (span?.optDouble(0) ?: Double.NaN) * 1000
                val to = (span?.optDouble(1) ?: Double.NaN) * 1000
                if (to > from) from.toLong()..to.toLong() else null
            }
            .sortedBy { it.first }
        // Two people may mark the same advert a little apart: it is still one stretch.
        val out = ArrayList<LongRange>()
        for (span in found) {
            val last = out.lastOrNull()
            if (last != null && span.first <= last.last) out[out.lastIndex] = last.first..maxOf(last.last, span.last) else out += span
        }
        return out
    }

    fun hash(id: String): String =
        MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
}
