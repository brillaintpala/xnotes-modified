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
    val messageImages: Map<Int, Bitmap> = emptyMap(),
    val thinkingContent: String = "",
    val answerContent: String = "",
    val phase: AiRequestPhase = AiRequestPhase.IDLE,
    val isResponding: Boolean = false,
    val statusText: String = "",
    val processSteps: List<String> = emptyList(),
    val lastSearchProvider: String? = null,
    /** Why the last question was answered without the web although search was on. */
    val searchNote: String? = null,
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

    /** One answer under way, in the chat it was asked in. */
    private class Run(val sessionId: String, val title: String) {
        var job: Job? = null
    }

    /**
     * The answer on screen. A run that is no longer this one has been left behind by a new chat or an
     * edited question, and stops at its own pace: it must not write over what is shown by then.
     */
    @Volatile
    private var active: Run? = null
    @Volatile
    private var lastHandledRequestId: String? = null

    private val _state = MutableStateFlow(AiChatUiState())
    val state: StateFlow<AiChatUiState> = _state.asStateFlow()

    /** Applies [change] while this run is still the one on screen. Safe from any thread. */
    private inline fun Run.update(crossinline change: (AiChatUiState) -> AiChatUiState) {
        _state.update { cur -> if (active === this) change(cur) else cur }
    }

    private fun begin(): Run = _state.value.let { Run(it.sessionId, it.title) }.also { active = it }

    /** Leaves the answer under way behind. What it wrote so far is kept in its own chat. */
    private fun abandon() {
        val run = active ?: return
        active = null
        run.job?.cancel()
    }

    fun shouldHandleRequest(requestId: String?): Boolean {
        if (requestId.isNullOrBlank() || requestId == lastHandledRequestId) return false
        lastHandledRequestId = requestId
        return true
    }

    fun init(context: Context) {
        AiChatStore.load(context.applicationContext)
    }

    fun newChat() {
        abandon()
        _state.value = AiChatUiState()
    }

    fun loadSession(session: AiChatSession) {
        // Picking the chat that is being answered goes back to it, rather than stopping the answer.
        if (session.id == _state.value.sessionId && _state.value.isResponding) return
        abandon()
        _state.value = AiChatUiState(
            sessionId = session.id,
            title = session.title,
            messages = session.messages,
        )
    }

    fun startFreshWithPrompt(context: Context, text: String, image: Bitmap? = null, title: String? = null) {
        init(context)
        abandon()
        val sid = UUID.randomUUID().toString()
        val resolvedTitle = title ?: if (image != null) "Cropped Question" else text.take(60)
        val initial = listOf(AiMessage(isUser = true, text = text, hasImage = image != null))
        val imgs = if (image != null) mapOf(0 to image) else emptyMap()
        _state.value = AiChatUiState(
            sessionId = sid,
            title = resolvedTitle,
            messages = initial,
            messageImages = imgs,
        )
        persistCurrent(context.applicationContext)
        runStream(context.applicationContext, initial)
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
        val newIdx = cur.messages.size
        val next = cur.messages + AiMessage(isUser = true, text = clean, hasImage = image != null)
        val nextImgs = if (image != null) cur.messageImages + (newIdx to image) else cur.messageImages
        _state.update { it.copy(sessionId = sid, title = title, messages = next, messageImages = nextImgs, errorText = null) }
        persistCurrent(context.applicationContext)
        runStream(context.applicationContext, next)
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
        runStream(context.applicationContext, trimmed)
    }

    fun editAndResubmit(context: Context, userMessageIndex: Int, newText: String) {
        init(context)
        val clean = newText.trim()
        if (clean.isEmpty()) return
        val cur = _state.value
        if (userMessageIndex !in cur.messages.indices || !cur.messages[userMessageIndex].isUser) return
        abandon()
        val preservedImage = cur.messageImages[userMessageIndex]
        val keptImgs = cur.messageImages.filterKeys { it <= userMessageIndex }
        val kept = cur.messages.take(userMessageIndex) + cur.messages[userMessageIndex].copy(
            text = clean,
            hasImage = preservedImage != null || cur.messages[userMessageIndex].hasImage,
        )
        _state.update {
            it.copy(
                messages = kept,
                messageImages = keptImgs,
                errorText = null,
                thinkingContent = "",
                answerContent = "",
            )
        }
        persistCurrent(context.applicationContext)
        runStream(context.applicationContext, kept)
    }

    fun stopGenerating() {
        active?.job?.cancel()
    }

    fun generateImage(context: Context, prompt: String) {
        init(context)
        val clean = prompt.trim()
        if (clean.isEmpty() || _state.value.isResponding) return
        val ctx = context.applicationContext
        val run = begin()
        _state.update { it.copy(isResponding = true, errorText = null, statusText = "Generating image...") }
        run.job = scope.launch {
            try {
                val bmp = NvidiaAiClient.generateImage(ctx, clean) { st -> run.update { it.copy(statusText = st) } }
                run.update { cur ->
                    val next = cur.messages +
                        AiMessage(isUser = true, text = "Generate image: $clean") +
                        AiMessage(isUser = false, text = "Generated image for: **$clean**")
                    cur.copy(
                        messages = next,
                        generatedImages = cur.generatedImages + (clean to bmp),
                    )
                }
                if (active === run) persistCurrent(ctx)
            } catch (e: CancellationException) {
                throw e // stopped by the user
            } catch (e: Exception) {
                run.update { it.copy(errorText = e.message ?: "Image generation failed.") }
            } finally {
                finish(run, ctx)
            }
        }
    }

    /** Closes [run] and goes on to what was queued behind it, unless it was left behind already. */
    private fun finish(run: Run, ctx: Context) {
        if (active !== run) return
        _state.update { it.copy(isResponding = false, statusText = "") }
        active = null
        drainQueue(ctx)
    }

    private fun runStream(ctx: Context, history: List<AiMessage>) {
        val run = begin()
        fun pushStep(step: String) = run.update { cur ->
            val steps = if (cur.processSteps.lastOrNull() == step) cur.processSteps else cur.processSteps + step
            cur.copy(statusText = step, processSteps = steps.takeLast(6))
        }
        val images = _state.value.messageImages
        _state.update {
            it.copy(
                isResponding = true,
                phase = AiRequestPhase.SENDING,
                thinkingContent = "",
                answerContent = "",
                statusText = AiRequestPhase.SENDING.label,
                processSteps = listOf(AiRequestPhase.SENDING.label),
                searchNote = null,
                errorText = null,
            )
        }
        run.job = scope.launch {
            var lastUiEmitMs = 0L
            // The run's own copy of what has arrived, for when it is stopped or left behind.
            var thinking = ""
            var answer = ""
            fun due(): Boolean {
                val now = System.currentTimeMillis()
                return (now - lastUiEmitMs >= UI_EMIT_MS).also { if (it) lastUiEmitMs = now }
            }
            try {
                // Optional grounded Web Search (Tavily first -> SearXNG fallback)
                var searchContext: String? = null
                var sources = ""
                val latestUserQuery = history.lastOrNull { it.isUser }?.text.orEmpty()
                if (WebSearchClient.isEnabled(ctx) && latestUserQuery.isNotBlank()) {
                    val searchRes = WebSearchClient.search(ctx, latestUserQuery) { st -> pushStep(st) }
                    if (searchRes.hits.isNotEmpty()) {
                        searchContext = WebSearchClient.formatForPrompt(searchRes)
                        sources = WebSearchClient.formatSources(searchRes.hits)
                        run.update { it.copy(lastSearchProvider = searchRes.provider) }
                    } else {
                        val why = searchRes.note?.takeIf { it.isNotBlank() } ?: "no results"
                        pushStep("Web search failed: $why")
                        run.update { it.copy(searchNote = "Answered without the web: $why.") }
                    }
                }

                val res = NvidiaAiClient.streamChat(
                    context = ctx,
                    history = history,
                    images = images,
                    extraSystemContext = searchContext,
                    onPhase = { ph -> run.update { it.copy(phase = ph) }; pushStep(ph.label) },
                    onThinkingDelta = { t ->
                        if (due()) {
                            thinking = t.toString()
                            run.update { it.copy(thinkingContent = thinking) }
                        }
                    },
                    onAnswerDelta = { a ->
                        if (due()) {
                            answer = a.toString()
                            run.update { it.copy(answerContent = answer) }
                        }
                    },
                )
                run.update {
                    it.copy(
                        messages = history + AiMessage(
                            isUser = false,
                            text = res.answer + sources,
                            thinking = res.thinking,
                            thinkingSeconds = res.thinkingSeconds,
                        ),
                        thinkingContent = "",
                        answerContent = "",
                        phase = AiRequestPhase.COMPLETED,
                    )
                }
                if (active === run) persistCurrent(ctx)
            } catch (e: CancellationException) {
                val written = answer.trim()
                val kept = if (written.isEmpty()) null
                else history + AiMessage(isUser = false, text = "$written\n\n*(Cancelled)*", thinking = thinking.trim())
                run.update { cur ->
                    cur.copy(
                        messages = kept ?: cur.messages,
                        thinkingContent = "",
                        answerContent = "",
                        phase = AiRequestPhase.CANCELLED,
                    )
                }
                if (active === run) persistCurrent(ctx)
                else if (kept != null && _state.value.sessionId != run.sessionId) {
                    AiChatStore.saveSession(ctx, AiChatSession(id = run.sessionId, title = run.title.take(80), messages = kept))
                }
                throw e
            } catch (e: Exception) {
                run.update {
                    it.copy(
                        thinkingContent = "",
                        answerContent = "",
                        phase = if (it.phase == AiRequestPhase.RATE_LIMITED) AiRequestPhase.RATE_LIMITED else AiRequestPhase.ERROR,
                        errorText = when (e) {
                            is java.net.UnknownHostException -> "Could not reach NVIDIA. Check your internet connection."
                            is java.net.SocketTimeoutException -> "NVIDIA took too long to answer. Try again, or pick a faster model."
                            else -> e.message ?: "Request failed."
                        },
                    )
                }
            } finally {
                finish(run, ctx)
            }
        }
    }

    /** How often a streaming answer is redrawn: every token would redraw the whole message each time. */
    private const val UI_EMIT_MS = 60L

    private fun drainQueue(ctx: Context) {
        val cur = _state.value
        if (cur.isResponding || cur.queue.isEmpty()) return
        val nextItem = cur.queue.first()
        val remaining = cur.queue.drop(1)
        val nextMsgs = cur.messages + AiMessage(isUser = true, text = nextItem.text, hasImage = nextItem.image != null)
        val nextImgs = if (nextItem.image != null) cur.messageImages + (nextMsgs.lastIndex to nextItem.image) else cur.messageImages
        _state.update { it.copy(queue = remaining, messages = nextMsgs, messageImages = nextImgs, errorText = null) }
        persistCurrent(ctx)
        runStream(ctx, nextMsgs)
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
