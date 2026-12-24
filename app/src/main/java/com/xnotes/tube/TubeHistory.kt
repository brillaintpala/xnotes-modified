package com.xnotes.tube

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.xnotes.platform.JsonStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * The videos Study Tube has been watching, newest first, so any of them can be taken up again from
 * the Continue watching row. Kept on this device beside the playback positions themselves; a video
 * watched to its end leaves the row.
 */
object TubeHistory {

    /** How many videos are remembered; the oldest go first. */
    private const val LIMIT = 20

    /** One video being watched, and how far it had got. */
    data class Entry(val video: TubeVideo, val positionMs: Long)

    private var store: JsonStore? = null

    /** Newest first. The pane watches this, so the row is always current. */
    val entries = mutableStateListOf<Entry>()

    fun init(context: Context) {
        if (store != null) return
        val s = JsonStore.tubeHistory(context.applicationContext)
        store = s
        val array = s.read().optJSONArray("videos") ?: JSONArray()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val video = TubeVideo(
                id = o.optString("id"),
                url = o.optString("url"),
                title = o.optString("title"),
                channel = o.optString("channel"),
                seconds = o.optLong("seconds"),
                live = o.optBoolean("live"),
                detail = o.optString("detail"),
                thumbnail = o.optString("thumbnail").takeIf { it.isNotBlank() },
            )
            if (video.id.isNotBlank() && video.title.isNotBlank()) {
                entries += Entry(video, o.optLong("positionMs"))
            }
        }
    }

    /** Notes [video] as watched as far as [positionMs], newest first. Local files never come here. */
    fun touch(video: TubeVideo, positionMs: Long) {
        if (video.id.startsWith("local/")) return
        val at = positionMs.coerceAtLeast(0L)
        val old = entries.indexOfFirst { it.video.id == video.id }
        if (old >= 0) entries.removeAt(old)
        entries.add(0, Entry(video, at))
        while (entries.size > LIMIT) entries.removeAt(entries.size - 1)
        save()
    }

    /** A video is finished or taken off the row by hand. */
    fun forget(id: String) {
        val old = entries.indexOfFirst { it.video.id == id }
        if (old >= 0) {
            entries.removeAt(old)
            save()
        }
    }

    fun clear() {
        entries.clear()
        save()
    }

    private fun save() {
        val array = JSONArray()
        for (entry in entries) {
            array.put(JSONObject().apply {
                put("id", entry.video.id)
                put("url", entry.video.url)
                put("title", entry.video.title)
                put("channel", entry.video.channel)
                put("seconds", entry.video.seconds)
                put("live", entry.video.live)
                put("detail", entry.video.detail)
                put("thumbnail", entry.video.thumbnail ?: "")
                put("positionMs", entry.positionMs)
            })
        }
        store?.write(JSONObject().put("videos", array))
    }
}
