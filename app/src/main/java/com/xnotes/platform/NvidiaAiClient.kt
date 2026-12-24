package com.xnotes.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/** NVIDIA answered with an HTTP error; [code] lets a caller tell a withdrawn model from a rate limit. */
class NvidiaHttpException(val code: Int, message: String) : IOException(message)

/** A drawn picture, and why a stand-in drew it instead of the model picked, when one did. */
class GeneratedImage(val bitmap: Bitmap, val note: String?)

/**
 * [history] as turns that alternate, each the places of its messages: a question that got no answer goes
 * with the one after it, because some models refuse two in a row, and one failed answer would then fail
 * every later question in the chat. A picture that was never drawn is no question for a chat model.
 */
internal fun turns(history: List<AiMessage>): List<List<Int>> {
    val out = ArrayList<MutableList<Int>>()
    for (i in history.indices) {
        val unanswered = history[i].isUser && history.getOrNull(i + 1)?.isUser == true
        if (unanswered && asksForPicture(history, i)) continue
        if (out.isNotEmpty() && history[out.last().first()].isUser == history[i].isUser) out.last() += i else out += mutableListOf(i)
    }
    return out
}

/** The catalogue after a refresh, and what to tell the user when their model was replaced. */
class ModelCatalogue(val models: List<NvidiaModel>, val notice: String?)

/**
 * NVIDIA NIM OpenAI-compatible client (https://build.nvidia.com):
 * - Streaming chat completions (SSE) with cancellation & truthful status callbacks
 * - Vision (base64 JPEG) with capability detection
 * - Text-to-Image generation via https://ai.api.nvidia.com/v1/genai/{model}
 * - Configurable Reasoning mode (off / low / high) for supported models
 * - Live auto-refreshing model catalog from /v1/models, whose rules are [NvidiaModels]
 * - One-shot completions and yes/no decisions for Study Tube's lesson check and captions
 */
object NvidiaAiClient {
    private const val PREFS = "notepad_nvidia_ai"
    private const val KEY_API = "api_key"
    private const val KEY_MODEL = "model"
    private const val KEY_VISION_MODEL = "vision_model"
    private const val KEY_IMAGE_GEN_MODEL = "image_gen_model"
    private const val KEY_REASONING_MODE = "reasoning_mode"
    private const val KEY_REASONING_RATE = "reasoning_rate"
    private const val KEY_CACHED_MODELS = "cached_text_models"
    private const val KEY_MODELS_UPDATED_AT = "models_updated_at"
    private const val KEY_DENIED = "denied_models"

    /** Answers that make a stand-in worth trying: the model is the problem, not the request. */
    private val UNAVAILABLE = setOf(403, 404, 410)

    private const val API_BASE = "https://integrate.api.nvidia.com/v1"
    private const val CHAT_ENDPOINT = "$API_BASE/chat/completions"
    private const val MODELS_ENDPOINT = "$API_BASE/models"
    private const val DECISION_ENDPOINT = "$API_BASE/systemone"
    private const val GENAI_BASE = "https://ai.api.nvidia.com/v1/genai"
    private const val CACHE_TTL_MS = 30L * 60L * 1000L // 30 minutes live auto-refresh

    /** Pictures sent with a turn: the newest ones, since each is a few hundred kilobytes of the request. */
    private const val MAX_IMAGES = 2

    const val DEFAULT_TEXT_MODEL = "nvidia/nemotron-3.5-super-vl-120b-a12b"
    const val DEFAULT_VISION_MODEL = "nvidia/nemotron-3.5-super-vl-120b-a12b"
    const val DEFAULT_IMAGE_GEN_MODEL = "black-forest-labs/flux.1-schnell"

    /** The image models NVIDIA hosts; the catalogue does not list them. */
    val IMAGE_GEN_MODELS: List<NvidiaModel> = listOf(
        "black-forest-labs/flux.1-schnell",
        "black-forest-labs/flux.1-dev",
        "black-forest-labs/flux.2-klein-4b",
        "black-forest-labs/flux-3-image-klein",
        "stabilityai/stable-diffusion-3-medium",
    ).map { NvidiaModel(it, vision = false, reasoning = false) }

    private const val SYSTEM_PROMPT =
        "You are a concise, accurate multimodal study and notepad assistant. " +
            "Respond in the user's language. Solve math, physics, chemistry, and coding questions " +
            "step-by-step with clear final answers. Format math with LaTeX (\$...\$ inline or \$\$...\$\$ display), " +
            "use Markdown tables for structured comparisons, and fenced code blocks for code. " +
            "Be honest about uncertainty and never fabricate tool runs."

    fun getApiKey(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_API, "").orEmpty().trim()

    /** The same cleaning the saved key gets: no quotes around it, no "Bearer " in front of it. */
    private fun cleanKey(key: String): String =
        key.trim().removeSurrounding("\"").removeSurrounding("'").removePrefix("Bearer ").removePrefix("bearer ").trim()

    fun setApiKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_API, cleanKey(key)).apply()
    }

    fun getModel(context: Context): String = savedModel(context, KEY_MODEL, DEFAULT_TEXT_MODEL)

    fun setModel(context: Context, model: String) = saveModel(context, KEY_MODEL, model, DEFAULT_TEXT_MODEL)

    fun getVisionModel(context: Context): String = savedModel(context, KEY_VISION_MODEL, DEFAULT_VISION_MODEL)

    fun setVisionModel(context: Context, model: String) = saveModel(context, KEY_VISION_MODEL, model, DEFAULT_VISION_MODEL)

    fun getImageGenModel(context: Context): String =
        prefs(context).getString(KEY_IMAGE_GEN_MODEL, "").orEmpty()
            .takeIf { saved -> IMAGE_GEN_MODELS.any { it.id == saved } } ?: DEFAULT_IMAGE_GEN_MODEL

    fun setImageGenModel(context: Context, model: String) = saveModel(context, KEY_IMAGE_GEN_MODEL, model, DEFAULT_IMAGE_GEN_MODEL)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The saved choice, unless it is one an earlier version shipped and NVIDIA no longer serves. */
    private fun savedModel(context: Context, key: String, default: String): String {
        val saved = prefs(context).getString(key, "").orEmpty().trim()
        if (saved.isEmpty()) return default
        return if (saved in NvidiaModels.RETIRED && catalogue(context).none { it.id == saved }) default else saved
    }

    private fun saveModel(context: Context, key: String, model: String, default: String) {
        prefs(context).edit().putString(key, model.trim().ifBlank { default }).apply()
    }

    /** Models that turned this account away, or have been withdrawn. */
    fun deniedModels(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_DENIED, emptySet()).orEmpty().toSet()

    /** Says [id] will not answer on this account, so the picker can say so and stand-ins come first. */
    fun reportUnavailable(context: Context, id: String) {
        prefs(context).edit().putStringSet(KEY_DENIED, deniedModels(context) + id).apply()
    }

    private fun clearUnavailable(context: Context, id: String) {
        prefs(context).edit().putStringSet(KEY_DENIED, deniedModels(context) - id).apply()
    }

    /** "off", "low", or "high" */
    fun getReasoningMode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_REASONING_MODE, "off")
            .orEmpty().ifBlank { "off" }

    fun setReasoningMode(context: Context, mode: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_REASONING_MODE, mode).apply()
    }

    /** Reasoning rate / effort slider value from 0.0f (fast/low) to 1.0f (deep/max). */
    fun getReasoningRate(context: Context): Float =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(KEY_REASONING_RATE, 0.5f)
            .coerceIn(0f, 1f)

    fun setReasoningRate(context: Context, rate: Float) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_REASONING_RATE, rate.coerceIn(0f, 1f)).apply()
    }

    @Volatile
    private var known: List<NvidiaModel>? = null

    /** The chat models to pick from: the live list as last fetched, or a built-in one before that. */
    fun catalogue(context: Context): List<NvidiaModel> = known ?: run {
        val saved = NvidiaModels.decode(prefs(context).getString(KEY_CACHED_MODELS, "").orEmpty())
            .filterNot { it.id in NvidiaModels.RETIRED && prefs(context).getLong(KEY_MODELS_UPDATED_AT, 0L) == 0L }
        saved.ifEmpty { NvidiaModels.FALLBACK }.also { known = it }
    }

    fun isModelCacheStale(context: Context): Boolean {
        val updatedAt = prefs(context).getLong(KEY_MODELS_UPDATED_AT, 0L)
        val hasCache = !prefs(context).getString(KEY_CACHED_MODELS, "").isNullOrBlank()
        return !hasCache || (System.currentTimeMillis() - updatedAt) !in 0..CACHE_TTL_MS
    }

    /** What NVIDIA's list says of [id] when it says anything, else what its name suggests. */
    fun isVisionModel(id: String): Boolean = known?.firstOrNull { it.id == id }?.vision ?: NvidiaModels.looksVision(id)

    fun supportsReasoning(id: String): Boolean = known?.firstOrNull { it.id == id }?.reasoning ?: NvidiaModels.looksReasoning(id)

    /** What NVIDIA says about the saved key. */
    sealed interface KeyCheck {
        /** NVIDIA answered with it: the key is good. */
        data object Accepted : KeyCheck

        /** NVIDIA refused the key itself (401): it is wrong, cut short, or withdrawn. */
        data object Refused : KeyCheck

        /** The key was not refused, but this is not the moment to call it good either. */
        class Unchecked(val why: String) : KeyCheck
    }

    /** What one probe of one model says about the key. */
    private sealed interface Probe {
        /** The chat went through — or only the quota was spent. The key is good. */
        data object Good : Probe

        /** NVIDIA refused the key itself. */
        data object BadKey : Probe

        /** The key got through, but this model is not one this account may use. */
        data object NoModel : Probe

        /** NVIDIA could not be asked properly. */
        class Trouble(val why: String) : Probe
    }

    private suspend fun probe(apiKey: String, model: String): Probe = runCatching {
        val payload = JSONObject()
            .put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi")))
            .put("max_tokens", 1)
            .put("stream", false)
        val conn = post(CHAT_ENDPOINT, apiKey, "application/json", 20_000)
        try {
            conn.droppedOnCancel { c ->
                c.send(payload)
                when (c.responseCode) {
                    in 200..299 -> Probe.Good
                    401 -> Probe.BadKey
                    403, 404, 410 -> Probe.NoModel
                    429 -> Probe.Good // authenticated; only the quota is spent
                    else -> Probe.Trouble("NVIDIA answered HTTP ${c.responseCode}")
                }
            }
        } finally {
            conn.disconnect()
        }
    }.getOrElse { Probe.Trouble("NVIDIA could not be reached") }

    /**
     * Whether NVIDIA accepts the saved key right now. A one-token chat probe is the only check that
     * proves it — the model list answers even for keys it does not take. Only 401 says the key
     * itself was refused. A model this account may not use (403/404/410) is no verdict on the key
     * at all — the probe asks another model before anything is concluded — and 429 proves it was
     * accepted, quota spent or not. A missing or unreachable key is not accepted either, but it is
     * said in its own words: the Study Gate opens only for keys NVIDIA confirmed.
     */
    suspend fun checkKey(context: Context): KeyCheck = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        if (apiKey.isEmpty()) return@withContext KeyCheck.Unchecked("no NVIDIA API key is set")
        // The picked model first, then the app's own default: a key that may not use the picked
        // one is still a good key, and must not be called refused over it.
        val models = listOf(getModel(context), DEFAULT_TEXT_MODEL).distinct().filter { it.isNotBlank() }
        var trouble = "NVIDIA could not be reached"
        var modelRefused = false
        repeat(2) {
            for (model in models) {
                when (val probe = probe(apiKey, model)) {
                    Probe.Good -> return@withContext KeyCheck.Accepted
                    Probe.BadKey -> return@withContext KeyCheck.Refused
                    Probe.NoModel -> modelRefused = true
                    is Probe.Trouble -> trouble = probe.why
                }
            }
        }
        if (modelRefused) {
            // The key was never refused — every model asked for was. That is model access, not a
            // bad key, and it must not be reported as one.
            KeyCheck.Unchecked("NVIDIA takes the key but refuses this account its models — check the key's model access in your NVIDIA account")
        } else {
            KeyCheck.Unchecked(trouble)
        }
    }

    /** Whether NVIDIA accepts the saved key; the plain form of [checkKey]. */
    suspend fun verifyKey(context: Context): Boolean = checkKey(context) == KeyCheck.Accepted

    /**
     * Fetches the live catalogue. A chosen model that was on the list before and has gone from it is
     * replaced, and the result says so; one the user typed in is left alone.
     */
    suspend fun refreshModels(context: Context): ModelCatalogue = withContext(Dispatchers.IO) {
        val before = catalogue(context).mapTo(HashSet()) { it.id }
        val apiKey = getApiKey(context)
        val conn = (URL(MODELS_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer $apiKey")
        }
        try {
            val body = conn.droppedOnCancel { readBody(it, "the model list") }
            val models = NvidiaModels.parse(body)
            if (models.isEmpty()) throw IOException("NVIDIA's model list came back empty. The saved list is still shown.")
            prefs(context).edit()
                .putString(KEY_CACHED_MODELS, NvidiaModels.encode(models))
                .putLong(KEY_MODELS_UPDATED_AT, System.currentTimeMillis())
                .apply()
            val savedText = prefs(context).getString(KEY_MODEL, "").orEmpty()
            val savedVision = prefs(context).getString(KEY_VISION_MODEL, "").orEmpty()
            known = models

            fun gone(id: String) = id.isNotEmpty() && models.none { it.id == id } && (id in before || id in NvidiaModels.RETIRED)
            var notice: String? = null
            if (gone(savedText)) {
                setModel(context, models.first().id)
                notice = "NVIDIA no longer offers ${NvidiaModels.displayName(savedText)}, so chats now use ${NvidiaModels.displayName(models.first().id)}."
            }
            if (gone(savedVision)) models.firstOrNull { it.vision }?.let { setVisionModel(context, it.id) }
            ModelCatalogue(models, notice)
        } finally {
            conn.disconnect()
        }
    }

    /** The response body, or the reason there is none in words. [what] names it in the message. */
    private fun readBody(conn: HttpURLConnection, what: String, model: String = ""): String {
        val code = conn.responseCode
        if (code in 200..299) return conn.inputStream.bufferedReader().use { it.readText() }
        val error = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        throw NvidiaHttpException(
            code,
            if (model.isEmpty() && code in 401..403) "NVIDIA refused $what (HTTP $code). Check your nvapi-... key in Settings."
            else NvidiaSseParser.mapHttpError(code, model, conn.getHeaderField("Retry-After"), errorMessage(error)),
        )
    }

    /** What an error body says went wrong, in any of the shapes NVIDIA uses. */
    private fun errorMessage(body: String): String? = runCatching {
        val o = JSONObject(body)
        listOf(o.optJSONObject("error")?.optString("message"), o.optString("detail"), o.optString("title"), o.optString("message"))
            .firstOrNull { !it.isNullOrBlank() && it != "null" }
    }.getOrNull()

    private fun post(url: String, apiKey: String, accept: String, readTimeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", accept)
        }

    private fun HttpURLConnection.send(payload: JSONObject) {
        outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
    }

    /**
     * One short answer read whole: no streaming, no thinking, and none of the chat's settings. An
     * unavailable [model] throws an [NvidiaHttpException], so a caller can go on to the next.
     */
    suspend fun complete(context: Context, model: String, system: String, user: String, maxTokens: Int = 512): String =
        withContext(Dispatchers.IO) {
            val apiKey = getApiKey(context)
            if (apiKey.isEmpty()) throw IOException("Add your NVIDIA API key in NVIDIA AI settings first.")
            val payload = JSONObject()
                .put("model", model)
                .put(
                    "messages",
                    JSONArray()
                        .put(JSONObject().put("role", "system").put("content", system))
                        .put(JSONObject().put("role", "user").put("content", user)),
                )
                .put("temperature", 0.1)
                .put("max_tokens", maxTokens)
                .put("stream", false)
            if (supportsReasoning(model)) payload.put("chat_template_kwargs", JSONObject().put("thinking", false).put("enable_thinking", false))
            val body = try {
                exchange(CHAT_ENDPOINT, apiKey, payload, model)
            } catch (e: NvidiaHttpException) {
                if (e.code != 400 || !payload.has("chat_template_kwargs")) throw e
                payload.remove("chat_template_kwargs") // a model that does not know the switch refuses the whole request
                exchange(CHAT_ENDPOINT, apiKey, payload, model)
            }
            val message = runCatching { JSONObject(body) }.getOrNull()?.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val content = message?.takeUnless { it.isNull("content") }?.optString("content").orEmpty()
            content.substringAfterLast("</think>").trim()
        }

    /**
     * Asks a decision model a yes/no question about [state] and returns how likely yes is, from 0 to
     * 1, or null when its answer holds no score. These models answer in one step, where a chat model
     * writes its answer out.
     */
    suspend fun decide(context: Context, model: String, state: String, question: String, yes: String, no: String): Double? =
        withContext(Dispatchers.IO) {
            val apiKey = getApiKey(context)
            if (apiKey.isEmpty()) throw IOException("Add your NVIDIA API key in NVIDIA AI settings first.")
            val asked = JSONObject()
                .put("type", "noul")
                .put("instructions", question)
                .put("criteria", JSONObject().put("true", yes).put("false", no))
            val payload = JSONObject().put("model", model).put("state", state).put("questions", JSONObject().put("answer", asked))
            val body = exchange(DECISION_ENDPOINT, apiKey, payload, model)
            val score = runCatching { JSONObject(body).getJSONObject("answers").getJSONObject("answer").getDouble("noul") }.getOrNull()
            score?.takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0)
        }

    private suspend fun exchange(url: String, apiKey: String, payload: JSONObject, model: String): String {
        val conn = post(url, apiKey, "application/json", 30_000)
        return try {
            conn.droppedOnCancel {
                it.send(payload)
                readBody(it, "the request", model)
            }
        } finally {
            conn.disconnect()
        }
    }

    private val _usage = MutableStateFlow(NvidiaApiUsage())
    val usage: StateFlow<NvidiaApiUsage> = _usage.asStateFlow()

    /** Result of a streamed chat turn with strictly separated thinking and answer buffers. */
    data class StreamResult(
        val answer: String,
        val thinking: String,
        val thinkingSeconds: Int,
        /** Why a stand-in answered instead of the model picked, when one did. */
        val note: String? = null,
    )

    /**
     * Streams a chat completion (SSE) with strict separation of internal reasoning (`thinking`)
     * and user-facing `answer`, real HTTP response-header inspection, and cancellation support.
     * [images] are the pictures of [history], by message index: the newest go with the request, so a
     * follow-up question can still be about the picture asked about before. The deltas are handed the
     * whole text so far, to be read during the call: it goes on growing afterwards.
     */
    suspend fun streamChat(
        context: Context,
        history: List<AiMessage>,
        images: Map<Int, Bitmap> = emptyMap(),
        extraSystemContext: String? = null,
        onPhase: (AiRequestPhase) -> Unit = {},
        onThinkingDelta: (CharSequence) -> Unit = {},
        onAnswerDelta: (CharSequence) -> Unit = {},
    ): StreamResult = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        if (apiKey.isEmpty()) {
            throw IOException("Missing NVIDIA API key. Tap Settings (sliders icon) and paste your free nvapi-... key from build.nvidia.com.")
        }

        onPhase(AiRequestPhase.SENDING)
        catalogue(context) // so the model's abilities come from the saved list, not only its name
        val currentModel = getModel(context)
        val shown = images.keys.filter { it in history.indices && history[it].isUser }.sortedDescending().take(MAX_IMAGES).toSet()
        val model = if (shown.isNotEmpty() && !isVisionModel(currentModel)) getVisionModel(context) else currentModel

        val messages = JSONArray().apply {
            val fullSystem = if (!extraSystemContext.isNullOrBlank()) {
                "$SYSTEM_PROMPT\n\n$extraSystemContext"
            } else {
                SYSTEM_PROMPT
            }
            put(JSONObject().put("role", "system").put("content", fullSystem))
            for (turn in turns(history)) {
                // Only ever send actual user/assistant final responses (never thinking or UI status)
                val text = turn.map { history[it].text }.filter { it.isNotBlank() }.joinToString("\n\n")
                val pictures = turn.filter { it in shown }.mapNotNull { images[it] }
                val content: Any = if (pictures.isEmpty()) text else JSONArray().apply {
                    put(JSONObject().put("type", "text").put("text", text.ifEmpty { "Solve or explain what is shown in this image." }))
                    for (picture in pictures) {
                        val url = "data:image/jpeg;base64," + bitmapToBase64Jpeg(picture)
                        put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", url)))
                    }
                }
                put(JSONObject().put("role", if (history[turn.first()].isUser) "user" else "assistant").put("content", content))
            }
        }

        val reasoning = getReasoningMode(context)
        val reasoningRate = getReasoningRate(context)
        val reasoningOn = reasoning != "off"
        val maxTokens = if (reasoningOn && supportsReasoning(model)) {
            (3072 + (reasoningRate * 5120).toInt()).coerceIn(3072, 8192)
        } else {
            4096
        }

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", if (reasoningOn) 0.6 else 0.3)
            .put("max_tokens", maxTokens)
            .put("stream", true)
            .put("stream_options", JSONObject().put("include_usage", true))

        if (supportsReasoning(model)) {
            if (reasoningOn) {
                // Only "low" and "high" are accepted across model families — super-vl takes
                // none/low/high, moonshotai low/high/max — and "medium" gets the request refused.
                val effort = when {
                    reasoningRate < 0.34f -> "low"
                    reasoningRate < 0.67f -> "high"
                    else -> if (model.startsWith("moonshotai/")) "max" else "high"
                }
                payload.put(
                    "chat_template_kwargs",
                    JSONObject().put("thinking", true).put("enable_thinking", true),
                )
                payload.put("reasoning_effort", effort)
            } else {
                // Explicitly disable thinking on server so Reasoning OFF actually works!
                payload.put(
                    "chat_template_kwargs",
                    JSONObject().put("thinking", false).put("enable_thinking", false),
                )
            }
        }

        // The model picked first; when it will not answer on this account, its stand-ins, the ones
        // this account has answered with before ahead of those it has refused already.
        val wantVision = shown.isNotEmpty()
        val tried = listOf(model) +
            NvidiaModels.fallbacks(catalogue(context), model, wantVision, deniedModels(context)).take(3)
        var first: NvidiaHttpException? = null
        for (candidate in tried) {
            payload.put("model", candidate)
            val result = try {
                try {
                    stream(apiKey, candidate, payload, onPhase, onThinkingDelta, onAnswerDelta)
                } catch (e: NvidiaHttpException) {
                    // A model that does not know one of the optional fields refuses the whole request, so ask again without them.
                    if (e.code != 400 || OPTIONAL_FIELDS.none { payload.has(it) }) throw e
                    OPTIONAL_FIELDS.forEach { payload.remove(it) }
                    stream(apiKey, candidate, payload, onPhase, onThinkingDelta, onAnswerDelta)
                }
            } catch (e: NvidiaHttpException) {
                if (e.code == 504) {
                    // It never started answering; that says nothing about the account, so just move on.
                    if (first == null) first = e
                    continue
                }
                if (e.code !in UNAVAILABLE) throw e
                reportUnavailable(context, candidate)
                if (first == null) first = e
                continue
            }
            if (candidate == model) return@withContext result
            clearUnavailable(context, candidate)
            // Keep answering with the model that did, so the next question starts there, unless the
            // one that failed was typed in by hand: that choice is the user's own.
            if (catalogue(context).any { it.id == model }) {
                if (model == currentModel) setModel(context, candidate)
                if (wantVision) setVisionModel(context, candidate)
            }
            return@withContext result.copy(note = "${refusalWording(first!!, model)} — this answer comes from '$candidate'")
        }
        val why = first!!
        if (tried.size == 1) throw why
        if (why.code == 504) {
            throw NvidiaHttpException(
                504,
                "No NVIDIA model started answering within ${STALL_MS / 1000} seconds. " +
                    "Check the connection, or pick another model from the dropdown.",
            )
        }
        throw NvidiaHttpException(
            why.code,
            "None of the ${tried.size} NVIDIA ${if (wantVision) "vision " else ""}models tried would answer " +
                "(HTTP ${why.code}). Pick another one from the dropdown" +
                if (why.code == 410) "." else ", or ask NVIDIA to enable them for your account.",
        )
    }

    private val OPTIONAL_FIELDS = listOf("chat_template_kwargs", "reasoning_effort", "stream_options")

    /** How long a model may stay totally silent before it counts as stalled: no headers, no lines. */
    private const val STALL_MS = 45_000L

    private suspend fun stream(
        apiKey: String,
        model: String,
        payload: JSONObject,
        onPhase: (AiRequestPhase) -> Unit,
        onThinkingDelta: (CharSequence) -> Unit,
        onAnswerDelta: (CharSequence) -> Unit,
    ): StreamResult {
        onPhase(AiRequestPhase.CONNECTING)
        val connection = post(CHAT_ENDPOINT, apiKey, "text/event-stream", STALL_MS.toInt())
        val answered = java.util.concurrent.atomic.AtomicBoolean(false)
        val stalled = java.util.concurrent.atomic.AtomicBoolean(false)

        val startedMs = System.currentTimeMillis()
        var firstAnswerMs = 0L

        return try {
            coroutineScope {
            // A model that never starts would hang the chat forever: HttpURLConnection gives a
            // blocked write no timeout at all. After STALL_MS of silence the connection is dropped
            // under the blocked call, which surfaces as the 504 the model loop moves past.
            val watchdog = launch {
                delay(STALL_MS)
                if (!answered.get()) {
                    stalled.set(true)
                    runCatching { connection.disconnect() }
                }
            }
            try {
            connection.droppedOnCancel { conn ->
                conn.send(payload)
                val code = conn.responseCode
                answered.set(true)

                // Capture actual NVIDIA API rate-limit headers (never fabricated)
                val headersMap = conn.headerFields.filterKeys { it != null }.mapKeys { it.key!! }
                _usage.update { prev -> NvidiaSseParser.updateUsageFromHeaders(prev, headersMap, model, code) }

                if (code !in 200..299) {
                    if (code == 429) onPhase(AiRequestPhase.RATE_LIMITED) else if (code != 400) onPhase(AiRequestPhase.ERROR)
                    val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    throw NvidiaHttpException(code, NvidiaSseParser.mapHttpError(code, model, _usage.value.retryAfterSeconds, errorMessage(errBody)))
                }

                onPhase(AiRequestPhase.THINKING)
                val parser = NvidiaSseParser()
                val thinkingBuf = StringBuilder()
                val answerBuf = StringBuilder()

                fun handleEvents(events: List<SseEvent>): Boolean {
                    for (ev in events) {
                        when (ev) {
                            is SseEvent.ThinkingDelta -> {
                                thinkingBuf.append(ev.text)
                                onThinkingDelta(thinkingBuf)
                            }
                            is SseEvent.AnswerDelta -> {
                                if (firstAnswerMs == 0L) {
                                    firstAnswerMs = System.currentTimeMillis()
                                    onPhase(AiRequestPhase.GENERATING)
                                }
                                answerBuf.append(ev.text)
                                onAnswerDelta(answerBuf)
                            }
                            is SseEvent.UsageUpdate -> {
                                _usage.update { prev ->
                                    prev.copy(
                                        lastPromptTokens = ev.promptTokens ?: prev.lastPromptTokens,
                                        lastCompletionTokens = ev.completionTokens ?: prev.lastCompletionTokens,
                                        lastTotalTokens = ev.totalTokens ?: prev.lastTotalTokens,
                                    )
                                }
                            }
                            is SseEvent.Failed -> throw IOException("NVIDIA stopped the answer: ${ev.message}")
                            is SseEvent.Done -> return true
                        }
                    }
                    return false
                }

                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        currentCoroutineContext().ensureActive()
                        if (handleEvents(parser.parseLine(line.orEmpty()))) break
                    }
                }
                handleEvents(parser.flush())

                val finalAnswer = answerBuf.toString().trim()
                val finalThinking = thinkingBuf.toString().trim()
                val thinkEndMs = if (firstAnswerMs > 0L) firstAnswerMs else System.currentTimeMillis()
                val thinkSec = (((thinkEndMs - startedMs) + 500L) / 1000L).toInt().coerceAtLeast(1)

                val resolvedAnswer = when {
                    finalAnswer.isNotEmpty() && finalAnswer != "null" -> finalAnswer
                    finalThinking.isNotEmpty() -> {
                        // Model reached max_tokens during thinking or emitted answer inside reasoning_content
                        val tail = finalThinking.split("\n\n").lastOrNull { it.isNotBlank() } ?: finalThinking
                        "$tail\n\n*(Note: Model spent its token budget while thinking. Increase the Reasoning Rate slider or turn Reasoning OFF for a fuller answer.)*"
                    }
                    else -> throw IOException("Model '$model' returned an empty response. Try another model or retry.")
                }
                onPhase(AiRequestPhase.COMPLETED)
                StreamResult(answer = resolvedAnswer, thinking = finalThinking, thinkingSeconds = thinkSec)
            }
            } finally {
                watchdog.cancel()
            }
            }
        } catch (e: IOException) {
            if (stalled.get()) {
                throw NvidiaHttpException(504, "'$model' did not start answering within ${STALL_MS / 1000} seconds")
            }
            throw e
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Generates an image using NVIDIA's GenAI endpoint:
     * https://ai.api.nvidia.com/v1/genai/{publisher}/{model}
     * When the model picked will not answer on this account, its stand-ins are tried, the ones this
     * account has drawn with before ahead of those it has refused already.
     */
    suspend fun generateImage(
        context: Context,
        prompt: String,
        onStatus: (String) -> Unit = {},
    ): GeneratedImage = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        if (apiKey.isEmpty()) {
            throw IOException("Missing NVIDIA API key. Paste your nvapi-... key in Settings.")
        }
        val model = getImageGenModel(context)
        val tried = listOf(model) + IMAGE_GEN_MODELS.map { it.id }.filter { it != model }
            .sortedBy { if (it in deniedModels(context)) 1 else 0 }
            .take(2)
        var first: NvidiaHttpException? = null
        for ((i, candidate) in tried.withIndex()) {
            onStatus("Generating image with $candidate...")
            val bitmap = try {
                generateImageOnce(apiKey, candidate, prompt)
            } catch (e: NvidiaHttpException) {
                if (e.code !in UNAVAILABLE) throw e
                reportUnavailable(context, candidate)
                if (first == null) first = e
                if (i + 1 < tried.size) onStatus("'$candidate' will not answer (HTTP ${e.code}) — trying '${tried[i + 1]}'...")
                continue
            }
            if (candidate == model) return@withContext GeneratedImage(bitmap, null)
            clearUnavailable(context, candidate)
            setImageGenModel(context, candidate)
            return@withContext GeneratedImage(bitmap, "${refusalWording(first!!, model)} — drawn by '$candidate' instead")
        }
        val why = first!!
        throw IOException("None of the image models would answer (HTTP ${why.code}). Pick another image model in Settings.")
    }

    private suspend fun generateImageOnce(apiKey: String, model: String, prompt: String): Bitmap {
        val connection = post("$GENAI_BASE/$model", apiKey, "application/json", 90_000)
        try {
            val body = connection.droppedOnCancel { conn ->
                conn.send(imageRequest(model, prompt))
                readBody(conn, "the image", model)
            }
            val root = JSONObject(body)
            val b64 = root.optJSONArray("artifacts")?.optJSONObject(0)?.optString("base64")
                ?: root.optString("image")
            if (b64.isNullOrBlank()) throw IOException("No image returned by NVIDIA GenAI.")
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw IOException("Could not decode generated image.")
        } finally {
            connection.disconnect()
        }
    }

    /** What to tell the user when [model] will not answer on this account. */
    private fun refusalWording(e: NvidiaHttpException, model: String): String {
        val said = e.message.orEmpty()
        return when {
            e.code == 410 || "retired" in said -> "'$model' has been retired"
            "not enabled" in said || "not have access" in said -> "NVIDIA has not enabled '$model' for your account"
            else -> "'$model' would not answer (HTTP ${e.code})"
        }
    }

    /** The request each family of image models takes; one it does not know a field of is refused. */
    private fun imageRequest(model: String, prompt: String): JSONObject {
        val body = JSONObject().put("prompt", prompt)
        return when {
            "stable-diffusion" in model -> body.put("aspect_ratio", "1:1").put("cfg_scale", 5).put("steps", 30)
            // The distilled models draw in four steps and take no guidance.
            "schnell" in model || "klein-4b" in model -> body.put("width", 1024).put("height", 1024).put("cfg_scale", 0).put("steps", 4)
            else -> body.put("width", 1024).put("height", 1024).put("cfg_scale", 3.5).put("steps", 28)
        }
    }

    private fun bitmapToBase64Jpeg(bmp: Bitmap): String {
        val maxDim = 1280
        val scaled = if (bmp.width > maxDim || bmp.height > maxDim) {
            val scale = maxDim.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
            Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            bmp
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        if (scaled !== bmp) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
