package com.xnotes.zenith

import android.content.Context
import java.io.File

/**
 * On-device persistence for [ZenithData], replacing the reference app's single-row Room table.
 *
 * xnotes does not ship Room, so the same blob is kept as `zenith.json` in the app's private
 * files directory. Reading and writing go through [encodeZenithData] / [decodeZenithData], and
 * nothing here touches the network.
 */
internal class ZenithStore(private val context: Context) {
    private val file = File(context.filesDir, "zenith.json")

    /** The saved JSON, or null when nothing has been written yet. */
    internal fun readJson(): String? = if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null

    /** The saved data, or a fresh local starter set when none exists or it cannot be read. */
    internal fun load(): ZenithData {
        val json = readJson()
        return if (json != null) runCatching { decodeZenithData(json) }.getOrElse { defaultZenithData() } else defaultZenithData()
    }

    /** Persist [data]; failures are swallowed so the caller keeps its in-memory copy. */
    internal fun save(data: ZenithData) {
        runCatching { file.writeText(encodeZenithData(data), Charsets.UTF_8) }
    }
}
