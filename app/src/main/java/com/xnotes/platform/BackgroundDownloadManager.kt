package com.xnotes.platform

import android.content.Context
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class DownloadStatus { QUEUED, DOWNLOADING, DONE, FAILED }

data class DownloadItem(
    val id: String,
    val fileName: String,
    val url: String,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val file: File? = null,
    val error: String? = null,
    val imported: Boolean = false,
    /** Whether the file turned out to be a PDF, whatever it is called; anything else cannot become a note. */
    val pdf: Boolean = false,
    /** What a download done elsewhere in the app is busy with right now, in words for the list. */
    val stage: String? = null,
) {
    val progress: Float?
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
}

/**
 * Parallel background download manager backed by [DownloadService] so downloads keep running
 * even when the user leaves the app. What was downloaded stays listed until it is cleared, also
 * after the app has been closed.
 */
object BackgroundDownloadManager {
    private const val MAX_PARALLEL = 4
    private const val MAX_REDIRECTS = 8
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 120_000

    /** How often a running download shows its progress in the list, and all of them in the notification. */
    private const val PROGRESS_MS = 250L
    private const val NOTICE_MS = 1000L

    /** A file still being written, named by its download so that two of one name do not share it. */
    private const val PART = ".part"
    private const val KEY_IMPORTED = "imported"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(MAX_PARALLEL)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val restored = AtomicBoolean()

    @Volatile
    private var noticedAt = 0L

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    fun downloadsDir(context: Context): File =
        File(context.applicationContext.filesDir, "notepad_downloads").apply { mkdirs() }

    /** Lists what earlier runs of the app downloaded, and drops what they left unfinished. */
    fun init(context: Context) {
        if (!restored.compareAndSet(false, true)) return
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        scope.launch {
            val imported = prefs(app).getStringSet(KEY_IMPORTED, null).orEmpty()
            val (unfinished, finished) = downloadsDir(app).listFiles().orEmpty().filter { it.isFile }.partition { it.name.endsWith(PART) }
            unfinished.filter { it.lastModified() < now }.forEach { it.delete() }
            val found = finished.sortedByDescending { it.lastModified() }.map { file ->
                DownloadItem(
                    id = UUID.randomUUID().toString(),
                    fileName = file.name,
                    url = "",
                    status = DownloadStatus.DONE,
                    bytesDownloaded = file.length(),
                    totalBytes = file.length(),
                    file = file,
                    imported = file.name in imported,
                    pdf = isPdf(file),
                )
            }
            _items.update { list -> list + found.filter { old -> list.none { it.file == old.file } } }
        }
    }

    // --- downloads done elsewhere in the app, listed here with their status like any other ---

    /**
     * Lists a download something else is running — a Study Tube video being joined into an MP4,
     * say — so the Downloads section shows it live and the notification counts it. Returns the id
     * it reports by.
     */
    fun beginExternal(context: Context, fileName: String, stage: String? = null): String {
        val app = context.applicationContext
        val id = UUID.randomUUID().toString()
        val item = DownloadItem(
            id = id,
            fileName = sanitizeFileName(fileName),
            url = "",
            status = DownloadStatus.DOWNLOADING,
            stage = stage,
        )
        _items.update { listOf(item) + it }
        syncService(app)
        return id
    }

    /**
     * How far an externally-run download has got, and what it is doing right now. A null [stage]
     * keeps the words it had, so plain progress ticks do not wipe them out.
     */
    fun updateExternal(context: Context, id: String, bytesDownloaded: Long, totalBytes: Long, stage: String?) {
        updateItem(id) { it.copy(bytesDownloaded = bytesDownloaded, totalBytes = totalBytes, stage = stage ?: it.stage) }
        val now = System.currentTimeMillis()
        if (now - noticedAt >= NOTICE_MS) syncService(context.applicationContext)
    }

    /** An externally-run download is over: its file, or why it failed. */
    fun finishExternal(context: Context, id: String, file: File?, error: String?) {
        val f = file?.takeIf { it.exists() }
        updateItem(id) {
            it.copy(
                fileName = f?.name ?: it.fileName,
                status = if (f != null) DownloadStatus.DONE else DownloadStatus.FAILED,
                bytesDownloaded = f?.length() ?: it.bytesDownloaded,
                totalBytes = f?.length() ?: it.totalBytes,
                file = f,
                pdf = f != null && isPdf(f),
                error = if (f != null) null else (error ?: "Download failed"),
                stage = null,
            )
        }
        syncService(context.applicationContext)
    }

    /** Whether an externally-run download was taken off the list — which means it should stop too. */
    fun externalGone(id: String): Boolean = _items.value.none { it.id == id }

    fun enqueueUrl(
        context: Context,
        url: String,
        suggestedFileName: String? = null,
        headers: Map<String, String> = emptyMap(),
        cookies: String? = null,
        userAgent: String? = null,
        mimeType: String? = null,
    ): String {
        val app = context.applicationContext
        val id = UUID.randomUUID().toString()
        val initialName = sanitizeFileName(
            suggestedFileName?.takeIf { it.isNotBlank() }
                ?: URLUtil.guessFileName(url, null, mimeType ?: "application/pdf")
        )
        val item = DownloadItem(
            id = id,
            fileName = initialName,
            url = url,
            status = DownloadStatus.QUEUED,
        )
        _items.update { listOf(item) + it }
        syncService(app)

        // Started once it can be found by its id, so it can be cancelled from its first moment.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                semaphore.withPermit {
                    performDownload(app, id, url, initialName, headers, cookies, userAgent)
                }
            } catch (_: CancellationException) {
                // Removed by user
            } catch (e: Exception) {
                updateItem(id) {
                    it.copy(status = DownloadStatus.FAILED, error = e.message ?: "Download failed")
                }
            } finally {
                jobs.remove(id)
                syncService(app)
            }
        }
        jobs[id] = job
        job.start()
        return id
    }

    private suspend fun performDownload(
        app: Context,
        id: String,
        url: String,
        initialName: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
    ) {
        updateItem(id) { it.copy(status = DownloadStatus.DOWNLOADING, error = null) }
        syncService(app)

        val temp = File(downloadsDir(app), "$id$PART")
        try {
            val origin = URL(url)
            var at = origin
            var name = initialName
            var redirects = 0
            while (true) {
                val conn = (at.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", userAgent ?: "Mozilla/5.0 (Android) Notepad")
                    // A token or a session is for the site it was given to, not for one that site sends us on to.
                    if (at.protocol == origin.protocol && at.host.equals(origin.host, ignoreCase = true)) {
                        if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
                        headers.forEach { (k, v) -> setRequestProperty(k, v) }
                    }
                }
                val next = conn.droppedOnCancel {
                    val code = it.responseCode
                    if (code in 300..399) return@droppedOnCancel it.getHeaderField("Location").orEmpty()
                    if (code !in 200..299) throw IOException("HTTP $code")
                    if (it.contentType.orEmpty().startsWith("text/html")) throw IOException("The site sent a web page, not a file")
                    name = nameFrom(it) ?: initialName
                    receive(app, id, it, name, temp)
                    null
                } ?: break
                if (next.isEmpty() || ++redirects > MAX_REDIRECTS) throw IOException("Too many redirects")
                at = URL(at, next)
            }
            currentCoroutineContext().ensureActive()
            val target = place(temp, name)
            val pdf = isPdf(target)
            updateItem(id) {
                it.copy(
                    fileName = target.name,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = target.length(),
                    totalBytes = target.length(),
                    file = target,
                    pdf = pdf,
                )
            }
            if (_items.value.none { it.id == id }) target.delete() // removed in its last moment
        } finally {
            temp.delete()
        }
    }

    private suspend fun receive(app: Context, id: String, conn: HttpURLConnection, name: String, temp: File) {
        val total = conn.contentLengthLong
        updateItem(id) { it.copy(fileName = name, totalBytes = total) }
        var downloaded = 0L
        var shownAt = 0L
        conn.inputStream.use { input ->
            temp.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    currentCoroutineContext().ensureActive()
                    output.write(buf, 0, read)
                    downloaded += read
                    val now = System.currentTimeMillis()
                    if (now - shownAt >= PROGRESS_MS) {
                        shownAt = now
                        updateItem(id) { it.copy(bytesDownloaded = downloaded, totalBytes = total) }
                        if (now - noticedAt >= NOTICE_MS) syncService(app)
                    }
                }
            }
        }
    }

    /** The name the server gives the file, with an ending that fits what it is. */
    private fun nameFrom(conn: HttpURLConnection): String? {
        val given = DownloadNames.fromDisposition(conn.getHeaderField("Content-Disposition"))?.let(::sanitizeFileName) ?: return null
        if ('.' in given) return given
        val ending = MimeTypeMap.getSingleton().getExtensionFromMimeType(conn.contentType?.substringBefore(';')?.trim())
        return if (ending == null) given else "$given.$ending"
    }

    /** Gives the finished [temp] its [name], or one like it when that is taken. One at a time, so no two take the same. */
    @Synchronized
    private fun place(temp: File, name: String): File {
        val target = uniqueFile(requireNotNull(temp.parentFile), name)
        if (!temp.renameTo(target)) {
            temp.copyTo(target)
            temp.delete()
        }
        return target
    }

    private fun isPdf(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(1024) // the mark may follow a few stray bytes
            val n = input.read(head).coerceAtLeast(0)
            "%PDF-" in String(head, 0, n, Charsets.ISO_8859_1)
        }
    }.getOrDefault(false)

    fun renameFile(context: Context, id: String, newNameRaw: String): Boolean {
        val current = _items.value.firstOrNull { it.id == id } ?: return false
        val file = current.file ?: return false
        if (!file.exists()) return false
        val clean = sanitizeFileName(newNameRaw.trim())
        if (clean.isEmpty()) return false
        val finalName = if (!clean.contains('.') && file.extension.isNotEmpty()) {
            "$clean.${file.extension}"
        } else {
            clean
        }
        val target = File(file.parentFile, finalName)
        if (target.absolutePath == file.absolutePath) return true
        if (target.exists()) return false
        val ok = file.renameTo(target)
        if (ok) {
            updateItem(id) { it.copy(fileName = target.name, file = target) }
            saveImported(context)
        }
        return ok
    }

    fun markImported(context: Context, id: String) {
        updateItem(id) { it.copy(imported = true) }
        saveImported(context)
    }

    fun deleteItem(context: Context, id: String) {
        val item = _items.value.firstOrNull { it.id == id }
        _items.update { list -> list.filterNot { it.id == id } }
        jobs.remove(id)?.cancel() // drops its connection and what it had written so far
        item?.file?.delete()
        saveImported(context)
        syncService(context.applicationContext)
    }

    /**
     * Takes everything that has ended off the list. Files the app downloaded itself go with it —
     * nothing else leads to them — but a file living outside the app's own directory, a video in
     * Downloads/Xnotes among them, is left where it is: the user can see that one elsewhere too.
     */
    fun clearCompleted(context: Context) {
        val app = context.applicationContext
        val (running, ended) = _items.value.partition { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
        val gone = ended.mapTo(HashSet()) { it.id }
        _items.update { list -> list.filterNot { it.id in gone } }
        val own = downloadsDir(app).absolutePath
        ended.forEach { item ->
            val f = item.file ?: return@forEach
            if (f.parentFile?.absolutePath == own) f.delete()
        }
        saveImported(context)
        if (running.isEmpty()) syncService(app)
    }

    private fun updateItem(id: String, transform: (DownloadItem) -> DownloadItem) {
        _items.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("notepad_downloads", Context.MODE_PRIVATE)

    private fun saveImported(context: Context) {
        val names = _items.value.filter { it.imported }.mapNotNullTo(HashSet()) { it.file?.name }
        prefs(context).edit().putStringSet(KEY_IMPORTED, names).apply()
    }

    private fun syncService(app: Context) {
        noticedAt = System.currentTimeMillis()
        val list = _items.value
        val active = list.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
        if (active.isEmpty()) {
            DownloadService.stop(app)
        } else {
            val knownTotal = active.filter { it.totalBytes > 0L }
            val pct = if (knownTotal.isNotEmpty()) {
                val sumDone = knownTotal.sumOf { it.bytesDownloaded }
                val sumTotal = knownTotal.sumOf { it.totalBytes }.coerceAtLeast(1L)
                ((sumDone * 100L) / sumTotal).toInt().coerceIn(0, 100)
            } else {
                -1
            }
            val title = active.firstOrNull { it.status == DownloadStatus.DOWNLOADING }?.fileName ?: "Downloading files…"
            DownloadService.update(app, active.size, pct, title)
        }
    }

    private fun sanitizeFileName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trim('.')
        return cleaned.ifEmpty { "download_${System.currentTimeMillis()}.pdf" }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (candidate.exists()) {
            candidate = File(dir, "${stem}_$n$ext")
            n++
        }
        return candidate
    }
}
