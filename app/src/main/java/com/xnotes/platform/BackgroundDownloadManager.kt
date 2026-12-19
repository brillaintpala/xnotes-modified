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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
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
    /** SAF staging document in the selected folder, deleted or renamed when a job completes. */
    val temporaryUri: String? = null,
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
    private const val MAX_DOWNLOAD_ATTEMPTS = 3
    private const val MAX_HLS_MANIFEST_BYTES = 4 * 1024 * 1024
    private const val MAX_HLS_KEY_BYTES = 64
    private const val MAX_HLS_VARIANTS = 64
    private const val MAX_HLS_SEGMENTS = 100_000
    private const val MAX_HLS_RETRY_DELAY_MS = 30_000L

    private class DownloadHttpException(
        val statusCode: Int,
        val retryAfterMillis: Long?,
        message: String,
    ) : IOException(message)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(MAX_PARALLEL)
    private val jobs = ConcurrentHashMap<String, Job>()
    private data class BlobSession(
        val app: Context,
        val temporaryUri: Uri,
        val fileName: String,
        val output: java.io.OutputStream,
        val mimeType: String?,
        val destinationTreeUri: String,
        var bytes: Long = 0L,
        var lastUpdateMs: Long = 0L,
    )
    private val blobSessions = ConcurrentHashMap<String, BlobSession>()
    private val treeLocks = ConcurrentHashMap<String, Any>()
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
                    val temporaryUri = obj.optString("temporaryUri").takeIf { it.isNotBlank() && it != "null" }
                    if (interrupted && temporaryUri != null) {
                        runCatching { DocumentsContract.deleteDocument(app.contentResolver, Uri.parse(temporaryUri)) }
                    }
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
                            temporaryUri = null,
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
                put("temporaryUri", item.temporaryUri ?: JSONObject.NULL)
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
                ?: URLUtil.guessFileName(url, null, mimeType)
        )
        if (destinationTreeUri.isNullOrBlank()) {
            _items.update { listOf(DownloadItem(id, initialName, url, DownloadStatus.FAILED, error = "Choose a download folder from the Home tab first.") ) + it }
            persistItems()
            return id
        }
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
                    it.copy(status = DownloadStatus.FAILED, error = e.message ?: "Download failed", temporaryUri = null)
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
        val name = sanitizeFileName(suggestedFileName.ifBlank { "download_${System.currentTimeMillis()}" })
        if (destinationTreeUri.isNullOrBlank()) {
            _items.update { listOf(DownloadItem(id, name, "blob:pw-live", DownloadStatus.FAILED, error = "Choose a download folder from the Home tab first.")) + it }
            persistItems()
            return ""
        }
        return runCatching {
            val temporary = createTemporaryDocument(app, destinationTreeUri, id, name, mimeType)
            val output = app.contentResolver.openOutputStream(temporary, "w")
                ?: throw IOException("The selected folder refused the download")
            blobSessions[id] = BlobSession(app, temporary, name, output, mimeType, destinationTreeUri)
            _items.update {
                listOf(DownloadItem(id, name, "blob:pw-live", DownloadStatus.DOWNLOADING, temporaryUri = temporary.toString())) + it
            }
            persistItems()
            syncService(app)
            id
        }.getOrElse { error ->
            _items.update { listOf(DownloadItem(id, name, "blob:pw-live", DownloadStatus.FAILED, error = error.message ?: "Could not create file in selected folder")) + it }
            persistItems()
            syncService(app)
            ""
        }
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
            val saved = finalizeTemporaryDocument(
                session.app, session.destinationTreeUri, session.temporaryUri, session.fileName, session.mimeType,
            )
            updateItem(id) {
                it.copy(
                    fileName = saved.second,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = session.bytes,
                    totalBytes = session.bytes,
                    savedUri = saved.first.toString(),
                    temporaryUri = null,
                )
            }
            syncService(session.app)
            true
        }.getOrElse { error ->
            runCatching { DocumentsContract.deleteDocument(session.app.contentResolver, session.temporaryUri) }
            val reason = error.message ?: "Could not finish the web download"
            updateItem(id) { it.copy(status = DownloadStatus.FAILED, error = reason, savedUri = null, temporaryUri = null, file = null) }
            syncService(session.app)
            false
        }
    }

    fun failBlobDownload(id: String, reason: String) {
        val session = blobSessions.remove(id)
        if (session != null) {
            runCatching { synchronized(session) { session.output.close() } }
            runCatching { DocumentsContract.deleteDocument(session.app.contentResolver, session.temporaryUri) }
            updateItem(id) { it.copy(status = DownloadStatus.FAILED, error = reason, temporaryUri = null) }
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
        val treeUri = destinationTreeUri?.takeIf { it.isNotBlank() }
            ?: throw IOException("Choose a download folder from the Home tab first.")
        if (isHlsUrl(url, mimeType)) {
            performHlsWithRetries(app, id, url, initialName, headers, cookies, userAgent, treeUri)
            return
        }

        var attempt = 0
        while (true) {
            attempt++
            updateItem(id) {
                it.copy(status = DownloadStatus.DOWNLOADING, bytesDownloaded = 0L, totalBytes = -1L, temporaryUri = null, error = null)
            }
            syncService(app)
            try {
                val conn = openDownloadConnection(url, headers, cookies, userAgent)
                try {
                    saveDownloadResponse(app, id, conn, initialName, mimeType, treeUri)
                } finally {
                    conn.disconnect()
                }
                return
            } catch (error: Exception) {
                if (attempt >= MAX_DOWNLOAD_ATTEMPTS || !isRetryableDownloadError(error)) throw error
                val waitMs = retryDelay(error, attempt)
                updateItem(id) { it.copy(error = "Connection interrupted; retrying (${attempt + 1}/$MAX_DOWNLOAD_ATTEMPTS)…") }
                syncService(app)
                sleepForRetry(waitMs)
            }
        }
    }

    private fun isHlsUrl(url: String, mimeType: String?): Boolean {
        val path = runCatching { Uri.parse(url).path.orEmpty() }.getOrDefault("")
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return path.endsWith(".m3u8", ignoreCase = true) || mime.contains("mpegurl") || mime == "application/x-mpegurl"
    }

    private fun isRetryableDownloadError(error: Throwable): Boolean = when (error) {
        is DownloadHttpException -> error.statusCode in setOf(408, 425, 429) || error.statusCode in 500..599
        is SocketTimeoutException, is SocketException -> true
        is IOException -> error.message.orEmpty().let { message ->
            !message.startsWith("HTTP 4") &&
                !message.contains("unsupported", ignoreCase = true) &&
                !message.contains("separate audio track", ignoreCase = true) &&
                !message.contains("instead of", ignoreCase = true)
        }
        else -> false
    }

    private fun retryDelay(error: Throwable, attempt: Int): Long {
        val retryAfter = (error as? DownloadHttpException)?.retryAfterMillis
        return retryAfter ?: (700L shl (attempt - 1).coerceIn(0, 5)).coerceAtMost(MAX_HLS_RETRY_DELAY_MS)
    }

    private fun sleepForRetry(millis: Long) {
        try {
            Thread.sleep(millis.coerceIn(250L, MAX_HLS_RETRY_DELAY_MS))
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Download cancelled while waiting to retry", interrupted)
        }
    }

    private fun parseRetryAfterMillis(value: String?): Long? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { seconds -> return (seconds.coerceAtLeast(0L) * 1_000L).coerceAtMost(MAX_HLS_RETRY_DELAY_MS) }
        return runCatching {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }
            val retryAt = format.parse(raw)?.time ?: return null
            (retryAt - System.currentTimeMillis()).coerceAtLeast(0L).coerceAtMost(MAX_HLS_RETRY_DELAY_MS)
        }.getOrNull()
    }

    private fun performHlsWithRetries(
        app: Context,
        id: String,
        url: String,
        initialName: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        treeUri: String,
    ) {
        var attempt = 0
        while (true) {
            attempt++
            updateItem(id) {
                it.copy(status = DownloadStatus.DOWNLOADING, bytesDownloaded = 0L, totalBytes = -1L, temporaryUri = null, error = null)
            }
            syncService(app)
            try {
                performHlsAttempt(app, id, url, initialName, headers, cookies, userAgent, treeUri)
                return
            } catch (error: Exception) {
                if (attempt >= MAX_DOWNLOAD_ATTEMPTS || !isRetryableDownloadError(error)) throw error
                val waitMs = retryDelay(error, attempt)
                updateItem(id) { it.copy(error = "Stream interrupted; restarting safely (${attempt + 1}/$MAX_DOWNLOAD_ATTEMPTS)…") }
                syncService(app)
                sleepForRetry(waitMs)
            }
        }
    }

    private fun performHlsAttempt(
        app: Context,
        id: String,
        sourceUrl: String,
        initialName: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        treeUri: String,
    ) {
        val effectiveHeaders = headers + mapOf("Accept" to "application/vnd.apple.mpegurl, application/x-mpegURL, */*;q=0.8")
        var (manifestText, manifestUrl) = fetchBoundedText(sourceUrl, effectiveHeaders, cookies, userAgent, MAX_HLS_MANIFEST_BYTES)
        val master = HlsPlaylistParser.parseMaster(manifestText, manifestUrl)
        if (master != null) {
            if (master.variants.size > MAX_HLS_VARIANTS) throw IOException("HLS master has too many quality variants")
            val muxedVariants = master.variants.filterNot { HlsPlaylistParser.hasSeparateAudio(it, master) }
            val chosen = HlsPlaylistParser.chooseVariant(master.copy(variants = muxedVariants))
                ?: HlsPlaylistParser.chooseVariant(master)
                ?: throw IOException("No supported HLS quality variant was found")
            if (HlsPlaylistParser.hasSeparateAudio(chosen, master)) {
                throw IOException("This HLS video uses a separate audio track; a safe combined download is not available for this stream")
            }
            val variant = fetchBoundedText(chosen.url, headers, cookies, userAgent, MAX_HLS_MANIFEST_BYTES)
            manifestText = variant.first
            manifestUrl = variant.second
        }
        val playlist = try {
            HlsPlaylistParser.parseMedia(manifestText, manifestUrl)
        } catch (unsupported: UnsupportedOperationException) {
            throw IOException(unsupported.message ?: "This HLS encryption mode is not supported", unsupported)
        } ?: throw IOException("The HLS playlist is empty or unsupported")
        if (playlist.segments.size > MAX_HLS_SEGMENTS) throw IOException("HLS playlist contains too many segments")

        val baseName = initialName.substringBeforeLast('.', initialName).ifBlank { "video" }
        val outputName = sanitizeFileName(
            baseName + (if (playlist.isLiveSnapshot) "-live-snapshot" else "") + ".${playlist.outputExtension}",
        )
        val outputMime = if (playlist.outputExtension == "mp4") "video/mp4" else "video/mp2t"
        val staging = createTemporaryDocument(app, treeUri, id, outputName, outputMime)
        var byteCount = 0L
        var lastProgressUpdateMs = 0L
        val keys = HashMap<String, ByteArray>()
        try {
            updateItem(id) { it.copy(fileName = outputName, totalBytes = -1L, temporaryUri = staging.toString()) }
            val output = app.contentResolver.openOutputStream(staging, "w")
                ?: throw IOException("The selected folder refused $outputName")
            val parts = listOfNotNull(playlist.initSegment) + playlist.segments
            output.use { out ->
                for (part in parts) {
                    val partHeaders = if (part.byteRange != null) {
                        effectiveHeaders + ("Range" to "bytes=${part.byteRange.offset}-${part.byteRange.offset + part.byteRange.length - 1}")
                    } else headers
                    val conn = openDownloadConnection(part.url, partHeaders, cookies, userAgent)
                    try {
                        val expectedRange = part.byteRange
                        if (expectedRange != null) {
                            val contentRange = conn.getHeaderField("Content-Range")
                                ?.substringAfter("bytes ", "")
                                ?.substringBefore('/')
                                ?.split('-', limit = 2)
                            val matchingPartial = conn.responseCode == HttpURLConnection.HTTP_PARTIAL &&
                                contentRange?.getOrNull(0)?.toLongOrNull() == expectedRange.offset &&
                                contentRange?.getOrNull(1)?.toLongOrNull() == expectedRange.offset + expectedRange.length - 1
                            val completeFromStart = expectedRange.offset == 0L && conn.contentLengthLong == expectedRange.length
                            if (!matchingPartial && !completeFromStart) {
                                throw IOException("Server ignored or misapplied the requested HLS byte range")
                            }
                        }
                        if (conn.contentType?.substringBefore(';')?.trim()?.equals("text/html", true) == true) {
                            throw IOException("The HLS server returned an HTML page instead of a media segment")
                        }
                        val input = conn.inputStream
                        val segmentInput = part.encryptionKey?.let { keyInfo ->
                            val key = keys.getOrPut(keyInfo.url) {
                                fetchHlsKey(keyInfo.url, headers, cookies, userAgent)
                            }
                            CipherInputStream(input, aes128Cipher(key, keyInfo, part.sequenceNumber))
                        } ?: input
                        segmentInput.use { stream ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val read = stream.read(buffer)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                byteCount += read
                                val now = System.currentTimeMillis()
                                if (now - lastProgressUpdateMs >= 250L) {
                                    lastProgressUpdateMs = now
                                    updateItem(id) { it.copy(bytesDownloaded = byteCount, totalBytes = -1L) }
                                    syncService(app)
                                }
                            }
                        }
                    } finally {
                        conn.disconnect()
                    }
                    updateItem(id) { it.copy(bytesDownloaded = byteCount, totalBytes = -1L) }
                    syncService(app)
                }
                out.flush()
            }
            if (byteCount == 0L) throw IOException("The HLS playlist returned no media bytes")
            val saved = finalizeTemporaryDocument(app, treeUri, staging, outputName, outputMime)
            updateItem(id) {
                it.copy(
                    fileName = saved.second,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = byteCount,
                    totalBytes = byteCount,
                    savedUri = saved.first.toString(),
                    temporaryUri = null,
                    error = null,
                )
            }
            syncService(app)
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(app.contentResolver, staging) }
            throw error
        }
    }

    private fun fetchBoundedText(
        url: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        maxBytes: Int,
    ): Pair<String, String> {
        val conn = openDownloadConnection(url, headers, cookies, userAgent)
        try {
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > maxBytes) throw IOException("HLS manifest exceeded the safe size limit")
                    out.write(buffer, 0, count)
                }
            }
            return out.toString(Charsets.UTF_8.name()) to conn.url.toString()
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchHlsKey(url: String, headers: Map<String, String>, cookies: String?, userAgent: String?): ByteArray {
        val conn = openDownloadConnection(url, headers, cookies, userAgent)
        try {
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buffer = ByteArray(64)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_HLS_KEY_BYTES) throw IOException("HLS AES-128 key has an invalid size")
                    out.write(buffer, 0, count)
                }
            }
            return out.toByteArray().takeIf { it.size == 16 }
                ?: throw IOException("HLS AES-128 key must be exactly 16 bytes")
        } finally {
            conn.disconnect()
        }
    }

    private fun aes128Cipher(key: ByteArray, info: HlsEncryptionKey, sequence: Long): Cipher {
        val ivText = info.ivHex ?: HlsPlaylistParser.sequenceIv(sequence)
        val normalized = ivText.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        if (normalized.length != 32 || normalized.any { it.digitToIntOrNull(16) == null }) {
            throw IOException("HLS AES-128 IV is malformed")
        }
        val iv = ByteArray(16) { index -> normalized.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
        return Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }
    }

    private fun openDownloadConnection(
        url: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
    ): HttpURLConnection {
        val original = URL(url)
        var currentUrl = url
        var redirects = 0
        while (true) {
            val current = URL(currentUrl)
            val sameOrigin = current.protocol.equals(original.protocol, true) &&
                current.host.equals(original.host, true) && current.port == original.port
            val connection = (current.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", userAgent ?: "Mozilla/5.0 (Android) Notepad")
                val webCookies = runCatching { android.webkit.CookieManager.getInstance().getCookie(currentUrl) }.getOrNull()
                val requestCookies = webCookies?.takeIf { it.isNotBlank() } ?: cookies?.takeIf { sameOrigin }
                if (!requestCookies.isNullOrBlank()) setRequestProperty("Cookie", requestCookies)
                headers.forEach { (key, value) ->
                    val sensitive = key.equals("Authorization", true) || key.equals("Origin", true) ||
                        key.equals("Cookie", true) || key.startsWith("X-", true)
                    if (!sensitive || sameOrigin) setRequestProperty(key, value)
                }
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank() || redirects >= 12) throw IOException("Too many redirects (HTTP $code)")
                currentUrl = URL(current, location).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                val message = runCatching { connection.errorStream?.bufferedReader()?.use { it.readText().take(256) } }.getOrNull()
                val retryAfter = parseRetryAfterMillis(connection.getHeaderField("Retry-After"))
                connection.disconnect()
                throw DownloadHttpException(
                    statusCode = code,
                    retryAfterMillis = retryAfter,
                    message = "HTTP $code${message?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""}",
                )
            }
            return connection
        }
    }

    private fun saveDownloadResponse(
        app: Context,
        id: String,
        conn: HttpURLConnection,
        initialName: String,
        mimeType: String?,
        treeUri: String,
    ) {
        var temporaryUri: Uri? = null
        try {
            val contentType = conn.contentType
            val disposition = conn.getHeaderField("Content-Disposition")
            val responseName = URLUtil.guessFileName(conn.url.toString(), disposition, contentType ?: mimeType)
            val responseExtension = URLUtil.guessFileName(conn.url.toString(), null, contentType ?: mimeType)
                .substringAfterLast('.', "")
                .takeIf { it.isNotBlank() && it.length <= 12 }
            val initialExtension = initialName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val initialBase = initialName.substringBeforeLast('.', initialName)
            val name = sanitizeFileName(
                when {
                    !disposition.isNullOrBlank() -> responseName
                    initialExtension.isBlank() && responseExtension != null -> "$initialBase.$responseExtension"
                    else -> initialName
                },
            )
            val total = conn.contentLengthLong
            val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (contentType?.substringBefore(';')?.trim()?.equals("text/html", true) == true && extension !in setOf("html", "htm")) {
                throw IOException("The server returned a web page instead of the requested download")
            }
            val staging = createTemporaryDocument(app, treeUri, id, name, contentType ?: mimeType)
            temporaryUri = staging
            updateItem(id) { it.copy(fileName = name, totalBytes = total, temporaryUri = staging.toString()) }
            val output = app.contentResolver.openOutputStream(staging, "w")
                ?: throw IOException("The selected folder refused $name")

            var downloaded = 0L
            var lastNotify = 0L
            conn.inputStream.use { input -> output.use { out ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    downloaded += read
                    val now = System.currentTimeMillis()
                    if (now - lastNotify >= 250L) {
                        lastNotify = now
                        updateItem(id) { it.copy(bytesDownloaded = downloaded, totalBytes = total) }
                        syncService(app)
                    }
                }
                out.flush()
            } }
            if (downloaded == 0L) throw IOException("The server returned an empty file")

            val saved = finalizeTemporaryDocument(app, treeUri, staging, name, contentType ?: mimeType)
            temporaryUri = null
            updateItem(id) {
                it.copy(
                    fileName = saved.second,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = downloaded,
                    totalBytes = downloaded,
                    file = null,
                    savedUri = saved.first.toString(),
                    temporaryUri = null,
                )
            }
        } catch (error: Exception) {
            temporaryUri?.let { runCatching { DocumentsContract.deleteDocument(app.contentResolver, it) } }
            throw error
        }
    }

    private fun createTemporaryDocument(
        app: Context,
        treeUriRaw: String,
        id: String,
        suggestedName: String,
        mimeType: String?,
    ): Uri {
        val tree = Uri.parse(treeUriRaw)
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val temporaryName = "xnotes-download-$id.part"
        val mime = mimeType?.substringBefore(';')?.takeIf { '/' in it } ?: "application/octet-stream"
        return DocumentsContract.createDocument(app.contentResolver, parent, mime, temporaryName)
            ?: throw IOException("The selected folder could not create $suggestedName")
    }

    /** Rename the in-folder staging document, falling back to an in-folder stream copy for providers
     * that do not implement rename. Download bytes never land in app-private storage. */
    private fun finalizeTemporaryDocument(
        app: Context,
        treeUriRaw: String,
        temporary: Uri,
        requestedName: String,
        mimeType: String?,
    ): Pair<Uri, String> {
        val lock = treeLocks.computeIfAbsent(treeUriRaw) { Any() }
        return synchronized(lock) {
            val tree = Uri.parse(treeUriRaw)
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
            val names = existingNames(app, tree, rootId)
            val finalName = uniqueName(requestedName, names)
            val renamed = runCatching {
                DocumentsContract.renameDocument(app.contentResolver, temporary, finalName)
            }.getOrNull()
            if (renamed != null) return@synchronized renamed to finalName

            val mime = mimeType?.substringBefore(';')?.takeIf { '/' in it } ?: "application/octet-stream"
            val destination = DocumentsContract.createDocument(app.contentResolver, parent, mime, finalName)
                ?: throw IOException("The selected folder could not finalize $finalName")
            try {
                val input = app.contentResolver.openInputStream(temporary)
                    ?: throw IOException("Could not read staged download")
                val output = app.contentResolver.openOutputStream(destination, "w")
                    ?: throw IOException("Could not write $finalName")
                input.use { src -> output.use { dst -> src.copyTo(dst); dst.flush() } }
                DocumentsContract.deleteDocument(app.contentResolver, temporary)
                return@synchronized destination to finalName
            } catch (error: Exception) {
                runCatching { DocumentsContract.deleteDocument(app.contentResolver, destination) }
                throw error
            }
        }
    }

    private fun existingNames(app: Context, tree: Uri, rootId: String): Set<String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        return app.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            val index = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            buildSet { while (index >= 0 && cursor.moveToNext()) add(cursor.getString(index).orEmpty().lowercase()) }
        }.orEmpty()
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
            runCatching { DocumentsContract.deleteDocument(session.app.contentResolver, session.temporaryUri) }
        }
        val item = _items.value.firstOrNull { it.id == id }
        item?.file?.delete()
        item?.savedUri?.let { uri ->
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(uri)) }
        }
        item?.temporaryUri?.let { uri ->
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
