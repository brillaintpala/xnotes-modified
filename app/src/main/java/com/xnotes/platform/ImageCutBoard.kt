package com.xnotes.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xnotes.core.model.ImageItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Executors

/** A persistent, private history of bitmap items cut from either editor canvas. */
data class ImageCutEntry(
    val id: String,
    val file: File,
    val createdAt: Long,
    val pinned: Boolean,
    val saving: Boolean = false,
)

object ImageCutBoard {
    private const val PREFS = "image_cut_board"
    private const val KEY_ENTRIES = "entries"
    private val io = Executors.newSingleThreadExecutor { task -> Thread(task, "xnotes-image-cut-board").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var loaded = false
    @Volatile private var loadQueued = false
    var isLoading by mutableStateOf(false)
        private set
    val entries = mutableStateListOf<ImageCutEntry>()

    /** Starts restoration off the UI thread; editor startup should not wait on a long cut history. */
    fun load(context: Context) {
        synchronized(this) {
            if (loaded || loadQueued) return
            loadQueued = true
            isLoading = true
        }
        val app = context.applicationContext
        io.execute {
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
            main.post {
                val currentIds = entries.mapTo(HashSet()) { it.id }
                entries.addAll(restored.filterNot { it.id in currentIds })
                sortEntries()
                loaded = true
                loadQueued = false
                isLoading = false
                if (raw != null && entries.count { !it.saving } != runCatching { JSONArray(raw).length() }.getOrDefault(-1)) persist(app)
            }
        }
    }

    /** Snapshot the original bytes of every selected image before the cut removes it from the note. */
    fun recordCut(context: Context, images: List<ImageItem>) {
        if (images.isEmpty()) return
        load(context)
        val app = context.applicationContext
        val directory = boardDirectory(app)
        val pending = images.mapNotNull { image ->
            val source = image.image.file.takeIf { it.isFile && it.length() > 0L } ?: return@mapNotNull null
            val id = UUID.randomUUID().toString()
            source to ImageCutEntry(id, File(directory, "$id.img"), System.currentTimeMillis(), false, saving = true)
        }
        if (pending.isEmpty()) return
        // Publish a visible pending row immediately. Copying a full-resolution photo can take a
        // moment; the user should still see the board entry if they open Paste straight after Cut.
        entries.addAll(0, pending.map { it.second })
        io.execute {
            val finished = pending.map { (source, entry) ->
                val ok = runCatching {
                    directory.mkdirs()
                    FileInputStream(source).use { input -> FileOutputStream(entry.file).use { output -> input.copyTo(output) } }
                    entry.file.length() > 0L
                }.getOrDefault(false)
                entry.id to ok
            }
            main.post {
                finished.forEach { (id, ok) ->
                    val index = entries.indexOfFirst { it.id == id }
                    if (index < 0) {
                        pending.firstOrNull { it.second.id == id }?.second?.file?.delete()
                    } else if (ok) {
                        entries[index] = entries[index].copy(saving = false)
                    } else {
                        entries.removeAt(index)
                    }
                }
                sortEntries()
                persist(app)
            }
        }
    }

    fun setPinned(context: Context, id: String, pinned: Boolean) {
        load(context)
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0 || entries[index].pinned == pinned) return
        entries[index] = entries[index].copy(pinned = pinned)
        sortEntries()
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
        val file = entries.firstOrNull { it.id == id && !it.saving }?.file ?: return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    @Synchronized
    private fun sortEntries() {
        val sorted = entries.sortedWith(compareByDescending<ImageCutEntry> { it.pinned }.thenByDescending { it.createdAt })
        if (sorted != entries) {
            entries.clear()
            entries.addAll(sorted)
        }
    }

    @Synchronized
    private fun persist(context: Context) {
        val json = JSONArray()
        entries.filterNot { it.saving }.forEach { entry ->
            json.put(JSONObject().put("id", entry.id).put("createdAt", entry.createdAt).put("pinned", entry.pinned))
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ENTRIES, json.toString()).apply()
    }

    private fun boardDirectory(context: Context) = File(context.filesDir, "image-cut-board")
}
