package com.xnotes.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * Pictures handed to NVIDIA AI: read off the main thread, turned the way the camera held them, and no
 * larger than a question needs, since a whole photo can take 200 MB once decoded.
 */
object AiImages {
    private const val MAX_PX = 2048

    /** [bmp] scaled down to at most [MAX_PX] on its long side — the size [load] hands back. */
    fun fit(bmp: Bitmap): Bitmap {
        val longSide = maxOf(bmp.width, bmp.height)
        if (longSide <= MAX_PX) return bmp
        val scale = MAX_PX.toFloat() / longSide
        val w = (bmp.width * scale).toInt().coerceAtLeast(1)
        val h = (bmp.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, w, h, true)
    }

    /** The picture at [uri], or null when it cannot be read. */
    suspend fun load(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()?.use { read(context, it) }
    }

    /** The picture encoded in [bytes], or null when it is not one. */
    suspend fun load(context: Context, bytes: ByteArray): Bitmap? = withContext(Dispatchers.IO) { read(context, bytes.inputStream()) }

    /** The picture in [file], or null when it cannot be read. */
    suspend fun load(file: File): Bitmap? = withContext(Dispatchers.IO) { runCatching { decode(file) }.getOrNull() }

    // A stream is read twice, for its size and then its pixels, and its EXIF data a third time: a file serves all three.
    private fun read(context: Context, input: InputStream): Bitmap? = runCatching {
        val file = File.createTempFile("ask-ai", null, context.cacheDir)
        try {
            file.outputStream().use { input.copyTo(it) }
            decode(file)
        } finally {
            file.delete()
        }
    }.getOrNull()

    private fun decode(file: File): Bitmap? {
        val bmp = ImageDecoder.decodeSampledFile(file.path, MAX_PX, MAX_PX) ?: return null
        val turn = ImageDecoder.exifTurn(file.path)
        if (turn == 0) return bmp
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
    }
}
