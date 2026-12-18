package com.xnotes.platform

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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
import org.json.JSONArray
import org.json.JSONObject

enum class DownloadStatus { QUEUED, DOWNLOADING, DONE, FAILED }

data class DownloadItem(
    val id: String,
    val fileName: String,
    val url: String,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val file: File? = null,
    /** Content URI of the copy saved into the user's SAF-granted folder, when one was requested. */
    val savedUri: String? = null,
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
    private const val PREFS_NAME = "background_download_history"
    private const val PREFS_ITEMS = "items"
    private const val MAX_BLOB_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 120_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(MAX_PARALLEL)
    private val jobs = ConcurrentHashMap<String, Job>()
    private data class SafCopy(val uri: String, val fileName: String)
    private data class BlobSession(
        val app: Context,
        val target: File,
        val temp: File,
        val output: java.io.FileOutputStream,
        val mimeType: String?,
        val destinationTreeUri: String?,
        var bytes: Long = 0L,
        var lastUpdateMs: Long = 0L,
    )
    private val blobSessions = ConcurrentHashMap<String, BlobSession>()
    private val initLock = Any()
    @Volatile private var appContext: Context? = null
    private var loadedFromDisk = false

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    fun downloadsDir(context: Context): File =
        File(context.applicationContext.filesDir, "notepad_downloads").apply { mkdirs() }

    /** Load saved download history before the Downloads tab is shown or a new job is queued. */
    fun initialize(context: Context) {
        val app = context.applicationContext
        synchronized(initLock) {
            appContext = app
            if (loadedFromDisk) return
            val stored = runCatching {
                val json = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(PREFS_ITEMS, "[]") ?: "[]"
                JSONArray(json)
            }.getOrNull()
            val restored = buildList {
                if (stored != null) for (i in 0 until stored.length()) {
                    val obj = stored.optJSONObject(i) ?: continue
                    val status = runCatching { DownloadStatus.valueOf(obj.optString("status")) }
                        .getOrDefault(DownloadStatus.FAILED)
                    val interrupted = status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING
                    val path = obj.optString("file").takeIf { it.isNotBlank() && it != "null" }
                    val localFile = path?.let(::File)?.takeIf { it.isFile && it.exists() }
                    val uri = obj.optString("savedUri").takeIf { it.isNotBlank() && it != "null" }
                    val recoveredFinishedFile = interrupted && (localFile != null || uri != null)
                    add(
                        DownloadItem(
                            id = obj.optString("id"),
                            fileName = obj.optString("fileName", "download"),
                            url = obj.optString("url"),
                            status = when {
                                recoveredFinishedFile -> DownloadStatus.DONE
                                interrupted -> DownloadStatus.FAILED
                                else -> status
                            },
                            bytesDownloaded = maxOf(obj.optLong("bytesDownloaded"), if (recoveredFinishedFile) localFile?.length() ?: 0L else 0L),
                            totalBytes = if (recoveredFinishedFile) localFile?.length() ?: obj.optLong("totalBytes", -1L) else obj.optLong("totalBytes", -1L),
                            file = localFile,
                            savedUri = uri,
                            error = when {
                                recoveredFinishedFile -> null
                                interrupted -> "Interrupted when the app was closed"
                                else -> obj.optString("error").takeIf { it.isNotBlank() && it != "null" }
                            },
                            imported = obj.optBoolean("imported"),
                        ),
                    )
                }
            }
            _items.value = restored
            downloadsDir(app).listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
            loadedFromDisk = true
            persistItems()
        }
    }

    /** Reconcile the log with completed PDF files left by older versions or interrupted app sessions. */
    fun reconcileLocalFiles(context: Context) {
        val app = context.applicationContext
        initialize(app)
        val dir = downloadsDir(app)
        val knownPaths = _items.value.mapNotNull { it.file?.absolutePath }.toSet()
        val recovered = dir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.length() > 0L && !it.name.endsWith(".part", ignoreCase = true) }
            ?.filter(::isPdfFile)
            ?.filter { it.absolutePath !in knownPaths }
            ?.map { file ->
                DownloadItem(
                    id = "recovered-${file.absolutePath.hashCode()}-${file.lastModified()}",
                    fileName = file.name,
                    url = "recovered-local-file",
                    status = DownloadStatus.DONE,
                    bytesDownloaded = file.length(),
                    totalBytes = file.length(),
                    file = file,
                )
            }
            ?.toList()
            .orEmpty()
        if (recovered.isNotEmpty()) {
            _items.update { current -> recovered + current }
            persistItems()
        }
    }

    private fun isPdfFile(file: File): Boolean {
        if (file.extension.equals("pdf", ignoreCase = true)) return true
        return runCatching {
            val header = ByteArray(5)
            file.inputStream().use { it.read(header) == header.size && String(header, Charsets.US_ASCII) == "%PDF-" }
        }.getOrDefault(false)
    }

    private fun persistItems() {
        val app = appContext ?: return
        val array = JSONArray()
        _items.value.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("fileName", item.fileName)
                put("url", item.url)
                put("status", item.status.name)
                put("bytesDownloaded", item.bytesDownloaded)
                put("totalBytes", item.totalBytes)
                put("file", item.file?.absolutePath ?: JSONObject.NULL)
                put("savedUri", item.savedUri ?: JSONObject.NULL)
                put("error", item.error ?: JSONObject.NULL)
                put("imported", item.imported)
            })
        }
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(PREFS_ITEMS, array.toString())
            .apply()
    }

    fun enqueueUrl(
        context: Context,
        url: String,
        suggestedFileName: String? = null,
        headers: Map<String, String> = emptyMap(),
        cookies: String? = null,
        userAgent: String? = null,
        mimeType: String? = null,
        destinationTreeUri: String? = null,
    ): String {
        val app = context.applicationContext
        initialize(app)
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
        persistItems()
        syncService(app)

        val job = scope.launch {
            try {
                semaphore.withPermit {
                    performDownload(app, id, url, initialName, headers, cookies, userAgent, mimeType, destinationTreeUri)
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

    fun recordFailure(context: Context, fileName: String, reason: String): String {
        val app = context.applicationContext
        initialize(app)
        val id = UUID.randomUUID().toString()
        _items.update {
            listOf(
                DownloadItem(
                    id = id,
                    fileName = sanitizeFileName(fileName),
                    url = "blob:pw-unavailable",
                    status = DownloadStatus.FAILED,
                    error = reason,
                ),
            ) + it
        }
        persistItems()
        return id
    }

    /** Start a streamed WebView blob download without passing it through another app or holding it all in memory. */
    fun beginBlobDownload(
        context: Context,
        suggestedFileName: String,
        mimeType: String?,
        destinationTreeUri: String? = null,
    ): String {
        val app = context.applicationContext
        initialize(app)
        val id = UUID.randomUUID().toString()
        return runCatching {
            val dir = downloadsDir(app)
            val name = sanitizeFileName(suggestedFileName.ifBlank { "download_${System.currentTimeMillis()}" })
            val target = uniqueFile(dir, name)
            val temp = File(dir, ".$id.part")
            val output = temp.outputStream()
            blobSessions[id] = BlobSession(app, target, temp, output, mimeType, destinationTreeUri)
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
            persistItems()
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
            updateItem(id) { it.copy(file = session.target, bytesDownloaded = session.target.length()) }
            val savedCopy = session.destinationTreeUri?.let {
                copyFileToGrantedTree(session.app, session.target, it, session.target.name, session.mimeType)
            }
            updateItem(id) {
                it.copy(
                    fileName = savedCopy?.fileName ?: session.target.name,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = session.target.length(),
                    totalBytes = session.target.length(),
                    file = session.target,
                    savedUri = savedCopy?.uri,
                )
            }
            syncService(session.app)
            true
        }.getOrElse { error ->
            session.temp.delete()
            val reason = error.message ?: "Could not finish the web download"
            updateItem(id) { item -> item.copy(status = DownloadStatus.FAILED, error = reason, file = session.target.takeIf { it.exists() }) }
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
        mimeType: String?,
        destinationTreeUri: String?,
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
            updateItem(id) { it.copy(fileName = target.name, totalBytes = total, file = target) }
            val savedCopy = destinationTreeUri?.let {
                copyFileToGrantedTree(app, target, it, target.name, contentType ?: mimeType)
            }

            updateItem(id) {
                it.copy(
                    fileName = savedCopy?.fileName ?: target.name,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = target.length(),
                    totalBytes = target.length(),
                    file = target,
                    savedUri = savedCopy?.uri,
                )
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun copyFileToGrantedTree(
        app: Context,
        source: File,
        treeUriRaw: String,
        suggestedName: String,
        mimeType: String?,
    ): SafCopy {
        val tree = Uri.parse(treeUriRaw)
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val existingNames = runCatching {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
            app.contentResolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                val index = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                buildSet { while (index >= 0 && cursor.moveToNext()) add(cursor.getString(index).orEmpty().lowercase()) }
            }.orEmpty()
        }.getOrDefault(emptySet())
        val name = uniqueName(suggestedName, existingNames)
        val mime = mimeType?.substringBefore(';')?.takeIf { '/' in it } ?: "application/octet-stream"
        val destination = runCatching {
            DocumentsContract.createDocument(app.contentResolver, parent, mime, name)
        }.getOrNull() ?: throw IOException("The selected Notepad folder could not create $name")
        return try {
            val output = app.contentResolver.openOutputStream(destination, "wt")
                ?: throw IOException("The selected Notepad folder refused $name")
            source.inputStream().use { input -> output.use { input.copyTo(it) } }
            SafCopy(destination.toString(), name)
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(app.contentResolver, destination) }
            throw IOException("Could not save $name to the selected Notepad folder: ${error.message ?: "storage error"}", error)
        }
    }

    private fun uniqueName(name: String, existingLowercase: Set<String>): String {
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        if (name.lowercase() !in existingLowercase) return name
        var index = 2
        var candidate: String
        do {
            candidate = "${stem}_$index$ext"
            index++
        } while (candidate.lowercase() in existingLowercase)
        return candidate
    }

    fun renameFile(id: String, newNameRaw: String): Boolean {
        val current = _items.value.firstOrNull { it.id == id } ?: return false
        val file = current.file?.takeIf { it.exists() }
        if (file == null && current.savedUri.isNullOrBlank()) return false
        val clean = sanitizeFileName(newNameRaw.trim())
        if (clean.isEmpty()) return false
        val extension = file?.extension?.takeIf { it.isNotEmpty() }
            ?: current.fileName.substringAfterLast('.', "").takeIf { it.isNotEmpty() }
        val finalName = if (!clean.contains('.') && extension != null) "$clean.$extension" else clean
        val target = file?.let { File(it.parentFile, finalName) }
        if (target?.absolutePath == file?.absolutePath && finalName == current.fileName) return true
        if (target?.exists() == true) return false

        val app = appContext
        val renamedUri = current.savedUri?.let { saved ->
            val context = app ?: return false
            runCatching {
                DocumentsContract.renameDocument(context.contentResolver, Uri.parse(saved), finalName)?.toString()
            }.getOrNull() ?: return false
        }
        if (file != null && target != null && !file.renameTo(target)) {
            if (renamedUri != null && app != null) {
                runCatching { DocumentsContract.renameDocument(app.contentResolver, Uri.parse(renamedUri), current.fileName) }
            }
            return false
        }
        updateItem(id) { it.copy(fileName = finalName, file = target ?: it.file, savedUri = renamedUri ?: it.savedUri) }
        return true
    }

    fun markImported(id: String) {
        updateItem(id) { item ->
            val hasCompletedFile = item.file?.isFile == true || !item.savedUri.isNullOrBlank()
            item.copy(
                imported = true,
                status = if (hasCompletedFile) DownloadStatus.DONE else item.status,
                error = if (hasCompletedFile) null else item.error,
            )
        }
    }

    fun deleteItem(context: Context, id: String) {
        jobs.remove(id)?.cancel()
        blobSessions.remove(id)?.let { session ->
            runCatching { synchronized(session) { session.output.close() } }
            session.temp.delete()
        }
        val item = _items.value.firstOrNull { it.id == id }
        item?.file?.delete()
        item?.savedUri?.let { uri ->
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(uri)) }
        }
        _items.update { list -> list.filterNot { it.id == id } }
        persistItems()
        syncService(context.applicationContext)
    }

    fun clearCompleted(context: Context) {
        val keep = _items.value.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
        (_items.value - keep.toSet()).forEach { item ->
            item.file?.delete()
            item.savedUri?.let { uri ->
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(uri)) }
            }
        }
        _items.value = keep
        persistItems()
        syncService(context.applicationContext)
    }

    private fun updateItem(id: String, transform: (DownloadItem) -> DownloadItem) {
        _items.update { list -> list.map { if (it.id == id) transform(it) else it } }
        persistItems()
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
