package com.xnotes.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.xnotes.core.model.ImageItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Executors
import androidx.compose.runtime.mutableStateListOf

/** A persistent, private history of bitmap items cut from either editor canvas. */
data class ImageCutEntry(
    val id: String,
    val file: File,
    val createdAt: Long,
    val pinned: Boolean,
)

object ImageCutBoard {
    private const val PREFS = "image_cut_board"
    private const val KEY_ENTRIES = "entries"
    private val io = Executors.newSingleThreadExecutor { task -> Thread(task, "xnotes-image-cut-board").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private var loaded = false
    val entries = mutableStateListOf<ImageCutEntry>()

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        val app = context.applicationContext
        val directory = boardDirectory(app).apply { mkdirs() }
        val raw = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ENTRIES, null)
        val restored = mutableListOf<ImageCutEntry>()
        if (!raw.isNullOrBlank()) runCatching {
            val json = JSONArray(raw)
            for (i in 0 until json.length()) {
                val item = json.getJSONObject(i)
                val id = item.optString("id")
                if (!id.matches(Regex("[A-Za-z0-9-]{8,64}"))) continue
                val file = File(directory, "$id.img")
                if (file.isFile && file.length() > 0L) restored += ImageCutEntry(
                    id, file, item.optLong("createdAt"), item.optBoolean("pinned"),
                )
            }
        }
        entries.clear()
        entries.addAll(restored.sortedByDescending { it.createdAt })
        loaded = true
        if (raw != null && restored.size != runCatching { JSONArray(raw).length() }.getOrDefault(-1)) persist(app)
    }

    /** Snapshot the original bytes of every selected image before the cut removes it from the note. */
    fun recordCut(context: Context, images: List<ImageItem>) {
        if (images.isEmpty()) return
        load(context)
        val app = context.applicationContext
        val sources = images.map { it.image.file }.filter { it.isFile && it.length() > 0L }
        if (sources.isEmpty()) return
        io.execute {
            val copied = sources.mapNotNull { source ->
                val id = UUID.randomUUID().toString()
                val destination = File(boardDirectory(app).apply { mkdirs() }, "$id.img")
                runCatching {
                    FileInputStream(source).use { input -> FileOutputStream(destination).use { output -> input.copyTo(output) } }
                    if (destination.length() > 0L) ImageCutEntry(id, destination, System.currentTimeMillis(), false)
                    else { destination.delete(); null }
                }.getOrElse { destination.delete(); null }
            }
            if (copied.isNotEmpty()) main.post {
                entries.addAll(0, copied)
                persist(app)
            }
        }
    }

    fun setPinned(context: Context, id: String, pinned: Boolean) {
        load(context)
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0 || entries[index].pinned == pinned) return
        entries[index] = entries[index].copy(pinned = pinned)
        persist(context.applicationContext)
    }

    fun delete(context: Context, id: String) {
        load(context)
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0) return
        val file = entries.removeAt(index).file
        persist(context.applicationContext)
        io.execute { file.delete() }
    }

    fun readBytes(context: Context, id: String): ByteArray? {
        load(context)
        val file = entries.firstOrNull { it.id == id }?.file ?: return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    @Synchronized
    private fun persist(context: Context) {
        val json = JSONArray()
        entries.forEach { entry ->
            json.put(JSONObject().put("id", entry.id).put("createdAt", entry.createdAt).put("pinned", entry.pinned))
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ENTRIES, json.toString()).apply()
    }

    private fun boardDirectory(context: Context) = File(context.filesDir, "image-cut-board")
}
