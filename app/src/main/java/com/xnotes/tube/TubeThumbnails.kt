package com.xnotes.tube

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

/** The pictures in Study Tube's lists, kept while there is room, so scrolling back over them fetches nothing. */
internal object TubeThumbnails {
    private const val ROOM_KB = 24 * 1024
    private const val TIMEOUT_MS = 15_000

    private val kept = object : LruCache<String, Bitmap>(ROOM_KB) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount / 1024 + 1
    }

    fun kept(url: String): Bitmap? = kept.get(url)

    /** The picture at [url], or null when it cannot be had. */
    suspend fun load(url: String): Bitmap? = kept(url) ?: withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL(url).openConnection()
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.getInputStream().use(BitmapFactory::decodeStream)
        }.getOrNull()?.also { kept.put(url, it) }
    }
}
