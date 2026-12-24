package com.xnotes.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File

/** One row of the built-in file explorer. */
data class DeviceEntry(val name: String, val file: File, val isDir: Boolean, val size: Long)

/**
 * What the built-in file explorer browses: the app's own storage, and the shared storage of the
 * device once the user has allowed it. Files are plain [File]s, so importing and exporting never
 * hands anything to another app.
 */
object DeviceFiles {

    /** App storage, always readable. */
    fun appRoot(context: Context): File = context.getExternalFilesDir(null) ?: context.filesDir

    /** Shared storage, or null while the app may not read it. */
    fun sharedRoot(context: Context): File? = Environment.getExternalStorageDirectory().takeIf { canBrowse(context) }

    /** Whether shared storage may be listed. */
    fun canBrowse(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    /**
     * The screen that grants shared storage, or null on Android 9 and older, where a permission
     * dialog asks instead.
     */
    fun grantIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                .setData(Uri.parse("package:${context.packageName}"))
        } else {
            null
        }

    /** The permission to ask for on Android 9 and older. */
    const val LEGACY_PERMISSION = Manifest.permission.WRITE_EXTERNAL_STORAGE

    /** [dir]'s contents, folders first, both by name; unreadable folders read as empty. */
    fun list(dir: File): List<DeviceEntry> =
        (dir.listFiles() ?: emptyArray())
            .filterNot { it.isHidden || it.name.startsWith('.') }
            .map { DeviceEntry(it.name, it, it.isDirectory, if (it.isFile) it.length() else 0L) }
            .sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))

    /** A name no file in [dir] holds yet, so saving never overwrites: "book.pdf", "book (2).pdf". */
    fun uniqueFile(dir: File, name: String): File {
        val taken = (dir.listFiles() ?: emptyArray()).mapTo(HashSet()) { it.name }
        if (name !in taken) return File(dir, name)
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (n in 2..999) {
            val tryName = "$stem ($n)$ext"
            if (tryName !in taken) return File(dir, tryName)
        }
        return File(dir, "$stem-${System.currentTimeMillis()}$ext")
    }

    /** "2.4 MB" and the like, for the file rows. */
    fun sizeLabel(size: Long): String = when {
        size >= 1 shl 30 -> "%.1f GB".format(size / 1024.0 / 1024.0 / 1024.0)
        size >= 1 shl 20 -> "%.1f MB".format(size / 1024.0 / 1024.0)
        size >= 1 shl 10 -> "%.0f kB".format(size / 1024.0)
        else -> "$size B"
    }

    /** Whether [name] is a file the app can turn into a note. */
    fun importable(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".pdf") || lower.endsWith(".xnote")
    }

    /** Whether [name] is a video the built-in player can play. */
    fun videoFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".mp4") || lower.endsWith(".m4v") || lower.endsWith(".mkv") ||
            lower.endsWith(".webm") || lower.endsWith(".avi") || lower.endsWith(".mov") ||
            lower.endsWith(".3gp") || lower.endsWith(".ts")
    }
}
