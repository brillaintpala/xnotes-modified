package com.xnotes.platform

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.HttpURLConnection

/**
 * Runs [block] on this connection and drops the connection the moment the caller is cancelled. A
 * blocking read does not notice cancellation, so without this Stop would wait for the next line or
 * the timeout. Call it on a background dispatcher: dropping a connection touches the network.
 */
internal suspend fun <T> HttpURLConnection.droppedOnCancel(block: suspend (HttpURLConnection) -> T): T = coroutineScope {
    val conn = this@droppedOnCancel
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            runCatching { conn.disconnect() }
        }
    }
    try {
        block(conn)
    } catch (e: IOException) {
        currentCoroutineContext().ensureActive() // the read failed because it was cancelled: say that instead
        throw e
    } finally {
        watcher.cancel()
    }
}
