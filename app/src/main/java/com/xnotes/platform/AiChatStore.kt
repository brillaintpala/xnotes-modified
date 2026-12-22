package com.xnotes.platform

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class AiMessage(
    val isUser: Boolean,
    val text: String,
    val hasImage: Boolean = false,
    val thinking: String = "",
    val thinkingSeconds: Int = 0,
)

data class AiChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val messages: List<AiMessage>,
)

/**
 * Local JSON store for NVIDIA AI chat sessions. All of it happens in order on one background thread:
 * the file grows with every chat kept, and a save rewrites the whole of it.
 */
object AiChatStore {
    private const val FILE_NAME = "notepad_ai_chats.json"
    private const val MAX_SESSIONS = 100

    @OptIn(ExperimentalCoroutinesApi::class)
    private val disk = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val _sessions = MutableStateFlow<List<AiChatSession>>(emptyList())
    val sessions: StateFlow<List<AiChatSession>> = _sessions.asStateFlow()

    /** Touched on [disk] only. */
    private var loaded = false

    fun load(context: Context) {
        val app = context.applicationContext
        disk.launch { ensureLoaded(app) }
    }

    fun saveSession(context: Context, session: AiChatSession) {
        if (session.messages.isEmpty()) return
        change(context) { list -> (listOf(session) + list.filterNot { it.id == session.id }).take(MAX_SESSIONS) }
    }

    fun deleteSession(context: Context, id: String) = change(context) { list -> list.filterNot { it.id == id } }

    private fun change(context: Context, edit: (List<AiChatSession>) -> List<AiChatSession>) {
        val app = context.applicationContext
        disk.launch {
            ensureLoaded(app)
            val updated = edit(_sessions.value)
            _sessions.value = updated
            write(app, updated)
        }
    }

    private fun store(app: Context) = AtomicFile(File(app.filesDir, FILE_NAME))

    private fun ensureLoaded(app: Context) {
        if (loaded) return
        loaded = true
        val file = store(app)
        val text = runCatching { file.readFully().toString(Charsets.UTF_8) }.getOrNull() ?: return
        runCatching { _sessions.value = parse(text) }.onFailure {
            // The next save would write over it, so whatever is still readable in it is kept aside.
            Log.w("AiChatStore", "Chat history unreadable, set aside", it)
            runCatching { file.baseFile.copyTo(File(app.filesDir, "$FILE_NAME.damaged"), overwrite = true) }
        }
    }

    private fun write(app: Context, list: List<AiChatSession>) {
        val file = store(app)
        val out = runCatching { file.startWrite() }.getOrNull() ?: return
        runCatching { out.write(serialize(list).toByteArray(Charsets.UTF_8)) }
            .onSuccess { file.finishWrite(out) }
            .onFailure { file.failWrite(out) }
    }

    internal fun parse(text: String): List<AiChatSession> {
        val arr = JSONArray(text)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { o ->
            val saved = o.optJSONArray("messages") ?: JSONArray()
            AiChatSession(
                id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
                title = o.optString("title", "AI Question"),
                timestampMs = o.optLong("timestampMs", 0L),
                messages = (0 until saved.length()).mapNotNull { saved.optJSONObject(it) }.map { m ->
                    AiMessage(
                        isUser = m.optBoolean("isUser", false),
                        text = m.optString("text", ""),
                        hasImage = m.optBoolean("hasImage", false),
                        thinking = m.optString("thinking", ""),
                        thinkingSeconds = m.optInt("thinkingSeconds", 0),
                    )
                },
            )
        }
    }

    internal fun serialize(list: List<AiChatSession>): String {
        val arr = JSONArray()
        for (s in list) {
            val messages = JSONArray()
            for (m in s.messages) {
                val o = JSONObject().put("isUser", m.isUser).put("text", m.text).put("hasImage", m.hasImage)
                if (m.thinking.isNotEmpty()) o.put("thinking", m.thinking)
                if (m.thinkingSeconds > 0) o.put("thinkingSeconds", m.thinkingSeconds)
                messages.put(o)
            }
            arr.put(JSONObject().put("id", s.id).put("title", s.title).put("timestampMs", s.timestampMs).put("messages", messages))
        }
        return arr.toString()
    }
}
