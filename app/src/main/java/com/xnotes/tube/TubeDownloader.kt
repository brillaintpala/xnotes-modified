package com.xnotes.tube

import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.net.HttpURLConnection
import java.net.URL

/** Makes the requests NewPipe Extractor asks for. No cookie is kept, so YouTube is never told who is watching. */
internal object TubeDownloader : Downloader() {

    /** Sent where the extractor does not name a client itself. */
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val TOO_MANY_REQUESTS = 429

    override fun execute(request: Request): Response {
        val conn = URL(request.url()).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.requestMethod = request.httpMethod()
            conn.setRequestProperty("User-Agent", USER_AGENT)
            for ((name, values) in request.headers()) {
                values.forEachIndexed { i, value -> if (i == 0) conn.setRequestProperty(name, value) else conn.addRequestProperty(name, value) }
            }
            request.dataToSend()?.let { body ->
                conn.doOutput = true // left to be buffered, so it can be sent again when a kept connection has gone stale
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            if (code == TOO_MANY_REQUESTS) throw ReCaptchaException("Too many requests", request.url())
            val stream = if (code >= HttpURLConnection.HTTP_BAD_REQUEST) conn.errorStream else conn.inputStream
            val body = stream?.bufferedReader()?.use { it.readText() }
            // The status line comes among the headers, under no name.
            val headers = conn.headerFields.entries.mapNotNull { (name, values) -> name?.let { it to values } }.toMap()
            return Response(code, conn.responseMessage.orEmpty(), headers, body, conn.url.toString())
        } finally {
            conn.disconnect()
        }
    }
}
