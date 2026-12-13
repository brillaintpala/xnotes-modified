package com.xnotes.platform

import android.content.Context
import android.graphics.Bitmap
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
import java.util.UUID

data class QueuedPrompt(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val image: Bitmap? = null,
)

data class AiChatUiState(
    val sessionId: String = UUID.randomUUID().toString(),
    val title: String = "New Chat",
    val messages: List<AiMessage> = emptyList(),
    val streamingReply: String = "",
    val isResponding: Boolean = false,
    val statusText: String = "",
    val errorText: String? = null,
    val queue: List<QueuedPrompt> = emptyList(),
    val generatedImages: List<Pair<String, Bitmap>> = emptyList(),
)

/**
 * Process-scoped background AI controller so NVIDIA AI keeps streaming & answering
 * even when the user closes the AI sheet to continue writing in their notes,
 * with a ChatGPT-style message queue for follow-ups sent while streaming.
 */
object AiChatController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null
    private var appContext: Context? = null

    private val _state = MutableStateFlow(AiChatUiState())
    val state: StateFlow<AiChatUiState> = _state.asStateFlow()

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
        AiChatStore.load(context.applicationContext)
    }

    fun newChat() {
        activeJob?.cancel()
        activeJob = null
        _state.value = AiChatUiState()
    }

    fun loadSession(session: AiChatSession) {
        activeJob?.cancel()
        activeJob = null
        _state.value = AiChatUiState(
            sessionId = session.id,
            title = session.title,
            messages = session.messages,
        )
    }

    fun startFreshWithPrompt(context: Context, text: String, image: Bitmap? = null, title: String? = null) {
        init(context)
        activeJob?.cancel()
        activeJob = null
        val sid = UUID.randomUUID().toString()
        val resolvedTitle = title ?: if (image != null) "Cropped Question" else text.take(60)
        val initial = listOf(AiMessage(isUser = true, text = text, hasImage = image != null))
        _state.value = AiChatUiState(
            sessionId = sid,
            title = resolvedTitle,
            messages = initial,
        )
        persistCurrent(context.applicationContext)
        runStream(context.applicationContext, initial, image)
    }

    /**
     * Sends a prompt immediately if idle, or queues it if NVIDIA AI is currently streaming.
     */
    fun sendOrQueue(context: Context, text: String, image: Bitmap? = null) {
        init(context)
        val clean = text.trim().ifBlank { if (image != null) "Solve or explain this image step-by-step." else "" }
        if (clean.isEmpty()) return

        val cur = _state.value
        if (cur.isResponding) {
            _state.update { it.copy(queue = it.queue + QueuedPrompt(text = clean, image = image)) }
            return
        }

        val isFirst = cur.messages.isEmpty()
        val sid = if (isFirst) UUID.randomUUID().toString() else cur.sessionId
        val title = if (isFirst) clean.take(60) else cur.title
        val next = cur.messages + AiMessage(isUser = true, text = clean, hasImage = image != null)
        _state.update { it.copy(sessionId = sid, title = title, messages = next, errorText = null) }
        persistCurrent(context.applicationContext)
        runStream(context.applicationContext, next, image)
    }

    fun removeFromQueue(id: String) {
        _state.update { st -> st.copy(queue = st.queue.filterNot { it.id == id }) }
    }

    fun regenerateLast(context: Context) {
        init(context)
        val cur = _state.value
        if (cur.isResponding || cur.messages.isEmpty()) return
        val trimmed = if (!cur.messages.last().isUser) cur.messages.dropLast(1) else cur.messages
        if (trimmed.isEmpty()) return
        _state.update { it.copy(messages = trimmed, errorText = null) }
        runStream(context.applicationContext, trimmed, image = null)
    }

    fun stopGenerating() {
        activeJob?.cancel()
    }

    fun generateImage(context: Context, prompt: String) {
        init(context)
        val clean = prompt.trim()
        if (clean.isEmpty() || _state.value.isResponding) return
        val ctx = context.applicationContext
        activeJob?.cancel()
        _state.update { it.copy(isResponding = true, errorText = null, statusText = "Generating image...") }
        activeJob = scope.launch {
            try {
                val bmp = NvidiaAiClient.generateImage(ctx, clean) { st ->
                    _state.update { it.copy(statusText = st) }
                }
                _state.update { cur ->
                    val next = cur.messages +
                        AiMessage(isUser = true, text = "Generate image: $clean") +
                        AiMessage(isUser = false, text = "Generated image for: **$clean**")
                    cur.copy(
                        messages = next,
                        generatedImages = cur.generatedImages + (clean to bmp),
                    )
                }
                persistCurrent(ctx)
            } catch (_: CancellationException) {
                // Stopped by user
            } catch (e: Exception) {
                _state.update { it.copy(errorText = e.message ?: "Image generation failed.") }
            } finally {
                _state.update { it.copy(isResponding = false, statusText = "") }
                activeJob = null
                drainQueue(ctx)
            }
        }
    }

    private fun runStream(ctx: Context, history: List<AiMessage>, image: Bitmap?) {
        activeJob?.cancel()
        _state.update {
            it.copy(
                isResponding = true,
                streamingReply = "",
                statusText = "Preparing request...",
                errorText = null,
            )
        }
        activeJob = scope.launch {
            try {
                val reply = NvidiaAiClient.streamChat(
                    context = ctx,
                    history = history,
                    image = image,
                    onStatus = { st -> _state.update { it.copy(statusText = st) } },
                    onDelta = { partial -> _state.update { it.copy(streamingReply = partial) } },
                )
                _state.update {
                    it.copy(
                        messages = history + AiMessage(isUser = false, text = reply),
                        streamingReply = "",
                    )
                }
                persistCurrent(ctx)
            } catch (_: CancellationException) {
                val partial = _state.value.streamingReply.trim()
                _state.update { cur ->
                    val updated = if (partial.isNotEmpty()) {
                        history + AiMessage(isUser = false, text = "$partial\n\n*(Stopped)*")
                    } else {
                        cur.messages
                    }
                    cur.copy(messages = updated, streamingReply = "")
                }
                persistCurrent(ctx)
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        streamingReply = "",
                        errorText = e.message ?: "Request failed.",
                    )
                }
            } finally {
                _state.update { it.copy(isResponding = false, statusText = "") }
                activeJob = null
                drainQueue(ctx)
            }
        }
    }

    private fun drainQueue(ctx: Context) {
        val cur = _state.value
        if (cur.isResponding || cur.queue.isEmpty()) return
        val nextItem = cur.queue.first()
        val remaining = cur.queue.drop(1)
        val nextMsgs = cur.messages + AiMessage(isUser = true, text = nextItem.text, hasImage = nextItem.image != null)
        _state.update { it.copy(queue = remaining, messages = nextMsgs, errorText = null) }
        persistCurrent(ctx)
        runStream(ctx, nextMsgs, nextItem.image)
    }

    private fun persistCurrent(ctx: Context) {
        val cur = _state.value
        if (cur.messages.isEmpty()) return
        AiChatStore.saveSession(
            ctx,
            AiChatSession(
                id = cur.sessionId,
                title = cur.title.take(80),
                timestampMs = System.currentTimeMillis(),
                messages = cur.messages,
            ),
        )
    }
}
