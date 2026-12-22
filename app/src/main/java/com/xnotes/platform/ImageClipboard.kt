package com.xnotes.platform

import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Image clipboard for Ask AI. A crop copied here goes on Android's own clipboard, so it also pastes
 * into notes and other apps, and pasting takes whatever image was copied last, wherever that was.
 */
object ImageClipboard {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The last crop copied here: what pastes when the system clipboard holds no image. */
    @Volatile
    private var last: Bitmap? = null

    fun copy(context: Context, bitmap: Bitmap, done: String = "Image copied — tap Paste Image in AI chat") {
        last = bitmap
        val app = context.applicationContext
        io.launch { SystemClipboard.putImage(app, bitmap, "Notepad AI") }
        Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
    }

    suspend fun paste(context: Context): Bitmap? {
        val bytes = withContext(Dispatchers.IO) {
            if (SystemClipboard.hasImage(context)) SystemClipboard.imageBytes(context) else null
        }
        return bytes?.let { AiImages.load(context, it) } ?: last
    }
}
