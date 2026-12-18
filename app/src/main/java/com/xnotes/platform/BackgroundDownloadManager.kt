package com.xnotes.platform

import android.content.Context
import android.util.Base64
import android.webkit.URLUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
) {
    val progress: Float?
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
}

/**
 * Parallel background download manager backed by [DownloadService] so downloads keep running
 * even when the user leaves the app.
 */
object BackgroundDownloadManager {
    private const val MAX_PARALLEL = 4
    private const val MAX_BLOB_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 120_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(MAX_PARALLEL)
    private val jobs = ConcurrentHashMap<String, Job>()
    private data class BlobSession(
        val app: Context,
        val target: File,
        val temp: File,
        val output: java.io.FileOutputStream,
        var bytes: Long = 0L,
        var lastUpdateMs: Long = 0L,
    )
    private val blobSessions = ConcurrentHashMap<String, BlobSession>()

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    fun downloadsDir(context: Context): File =
        File(context.applicationContext.filesDir, "notepad_downloads").apply { mkdirs() }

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

        val job = scope.launch {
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
        return id
    }

    /** Start a streamed WebView blob download without passing it through another app or holding it all in memory. */
    fun beginBlobDownload(context: Context, suggestedFileName: String, mimeType: String?): String {
        val app = context.applicationContext
        val id = UUID.randomUUID().toString()
        return runCatching {
            val dir = downloadsDir(app)
            val name = sanitizeFileName(suggestedFileName.ifBlank { "download_${System.currentTimeMillis()}" })
            val target = uniqueFile(dir, name)
            val temp = File(dir, ".$id.part")
            val output = temp.outputStream()
            blobSessions[id] = BlobSession(app, target, temp, output)
            _items.update {
                listOf(
                    DownloadItem(
                        id = id,
                        fileName = target.name,
                        url = "blob:pw-live",
                        status = DownloadStatus.DOWNLOADING,
                    ),
                ) + it
            }
            syncService(app)
            id
        }.getOrElse { "" }
    }

    /** Append one Base64-encoded chunk from the PW page's Blob stream. */
    fun writeBlobDownloadChunk(id: String, base64Chunk: String): Boolean {
        val session = blobSessions[id] ?: return false
        return runCatching {
            val bytes = Base64.decode(base64Chunk, Base64.DEFAULT)
            synchronized(session) {
                if (session.bytes + bytes.size > MAX_BLOB_DOWNLOAD_BYTES) {
                    throw IOException("Web download exceeds the 2 GB in-app limit")
                }
                session.output.write(bytes)
                session.bytes += bytes.size
                val now = System.currentTimeMillis()
                if (now - session.lastUpdateMs >= 250L) {
                    session.lastUpdateMs = now
                    updateItem(id) { it.copy(bytesDownloaded = session.bytes) }
                    syncService(session.app)
                }
            }
            true
        }.getOrElse {
            failBlobDownload(id, it.message ?: "Could not save the web download")
            false
        }
    }

    fun finishBlobDownload(id: String): Boolean {
        val session = blobSessions.remove(id) ?: return false
        return runCatching {
            synchronized(session) { session.output.use { it.flush() } }
            if (!session.temp.renameTo(session.target)) {
                session.temp.copyTo(session.target, overwrite = true)
                session.temp.delete()
            }
            updateItem(id) {
                it.copy(
                    status = DownloadStatus.DONE,
                    bytesDownloaded = session.target.length(),
                    totalBytes = session.target.length(),
                    file = session.target,
                )
            }
            syncService(session.app)
            true
        }.getOrElse { error ->
            session.temp.delete()
            val reason = error.message ?: "Could not finish the web download"
            updateItem(id) { item -> item.copy(status = DownloadStatus.FAILED, error = reason) }
            syncService(session.app)
            false
        }
    }

    fun failBlobDownload(id: String, reason: String) {
        val session = blobSessions.remove(id)
        if (session != null) {
            runCatching { synchronized(session) { session.output.close() } }
            session.temp.delete()
            updateItem(id) { it.copy(status = DownloadStatus.FAILED, error = reason) }
            syncService(session.app)
        }
    }

    private fun performDownload(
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

        var currentUrl = url
        var redirects = 0
        var conn: HttpURLConnection
        while (true) {
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", userAgent ?: "Mozilla/5.0 (Android) Notepad")
                if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || redirects >= 8) {
                    throw IOException("Too many redirects (HTTP $code)")
                }
                currentUrl = URL(URL(currentUrl), loc).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IOException("HTTP $code")
            }
            break
        }

        try {
            val disposition = conn.getHeaderField("Content-Disposition")
            val contentType = conn.contentType
            val resolvedName = sanitizeFileName(
                if (!disposition.isNullOrBlank()) {
                    URLUtil.guessFileName(currentUrl, disposition, contentType)
                } else {
                    initialName
                }
            )
            val total = conn.contentLengthLong
            val dir = downloadsDir(app)
            val target = uniqueFile(dir, resolvedName)
            val temp = File(dir, "${target.name}.part")

            updateItem(id) { it.copy(fileName = target.name, totalBytes = total) }

            var downloaded = 0L
            var lastNotify = 0L
            conn.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastNotify >= 250L) {
                            lastNotify = now
                            updateItem(id) { it.copy(bytesDownloaded = downloaded, totalBytes = total) }
                            syncService(app)
                        }
                    }
                }
            }

            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }

            updateItem(id) {
                it.copy(
                    fileName = target.name,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = target.length(),
                    totalBytes = target.length(),
                    file = target,
                )
            }
        } finally {
            conn.disconnect()
        }
    }

    fun renameFile(id: String, newNameRaw: String): Boolean {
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
        }
        return ok
    }

    fun markImported(id: String) {
        updateItem(id) { it.copy(imported = true) }
    }

    fun deleteItem(context: Context, id: String) {
        jobs.remove(id)?.cancel()
        blobSessions.remove(id)?.let { session ->
            runCatching { synchronized(session) { session.output.close() } }
            session.temp.delete()
        }
        val item = _items.value.firstOrNull { it.id == id }
        item?.file?.delete()
        _items.update { list -> list.filterNot { it.id == id } }
        syncService(context.applicationContext)
    }

    fun clearCompleted(context: Context) {
        _items.update { list -> list.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING } }
        syncService(context.applicationContext)
    }

    private fun updateItem(id: String, transform: (DownloadItem) -> DownloadItem) {
        _items.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private fun syncService(app: Context) {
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
