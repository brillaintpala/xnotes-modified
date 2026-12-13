package com.xnotes.platform

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight client for NVIDIA NIM OpenAI-compatible API (https://build.nvidia.com).
 * Supports text chat, vision (base64 JPEG), capability detection, and live auto-updating models.
 */
object NvidiaAiClient {
    private const val PREFS = "notepad_nvidia_ai"
    private const val KEY_API = "api_key"
    private const val KEY_MODEL = "model"
    private const val KEY_VISION_MODEL = "vision_model"
    private const val KEY_CACHED_TEXT_MODELS = "cached_text_models"
    private const val KEY_CACHED_VISION_MODELS = "cached_vision_models"
    private const val KEY_MODELS_UPDATED_AT = "models_updated_at"

    private const val CHAT_ENDPOINT = "https://integrate.api.nvidia.com/v1/chat/completions"
    private const val MODELS_ENDPOINT = "https://integrate.api.nvidia.com/v1/models"
    private const val CACHE_TTL_MS = 30L * 60L * 1000L // 30 minutes live auto-refresh

    const val DEFAULT_TEXT_MODEL = "meta/llama-4-maverick-17b-128e-instruct"
    const val DEFAULT_VISION_MODEL = "meta/llama-4-maverick-17b-128e-instruct"

    /** Current non-EOL NVIDIA NIM flagship text & multimodal models (fallback before first live fetch). */
    val FALLBACK_TEXT_MODELS: List<String> = listOf(
        "meta/llama-4-maverick-17b-128e-instruct",
        "meta/llama-4-scout-17b-16e-instruct",
        "deepseek-ai/deepseek-v3.2",
        "deepseek-ai/deepseek-v3.1",
        "deepseek-ai/deepseek-r1",
        "qwen/qwen3-235b-a22b",
        "qwen/qwen3-32b",
        "moonshotai/kimi-k2.5",
        "moonshotai/kimi-k2-instruct",
        "nvidia/llama-3.1-nemotron-ultra-253b-v1",
        "nvidia/llama-3.3-nemotron-super-49b-v1",
        "google/gemma-3-27b-it",
        "google/gemma-3-12b-it",
        "mistralai/mistral-large-2-instruct",
        "mistralai/mistral-small-3.1-24b-instruct-2503",
        "microsoft/phi-4-multimodal-instruct",
        "qwen/qwen2.5-vl-72b-instruct",
        "qwen/qwen2.5-72b-instruct",
        "meta/llama-3.3-70b-instruct",
        "meta/llama-3.2-90b-vision-instruct",
    )

    val FALLBACK_VISION_MODELS: List<String> = listOf(
        "meta/llama-4-maverick-17b-128e-instruct",
        "meta/llama-4-scout-17b-16e-instruct",
        "moonshotai/kimi-k2.5",
        "google/gemma-3-27b-it",
        "google/gemma-3-12b-it",
        "qwen/qwen2.5-vl-72b-instruct",
        "microsoft/phi-4-multimodal-instruct",
        "mistralai/mistral-small-3.1-24b-instruct-2503",
        "mistralai/pixtral-12b-2409",
        "meta/llama-3.2-90b-vision-instruct",
        "meta/llama-3.2-11b-vision-instruct",
    )

    private const val SYSTEM_PROMPT =
        "You are a concise, accurate study and homework assistant inside a note-taking app. " +
            "Solve math, physics, chemistry, and general questions step-by-step with clear final answers. " +
            "Format math equations with LaTeX (\$...\$ inline or \$\$...\$\$ display), use Markdown tables " +
            "when comparing values, and use fenced code blocks for code."

    fun getApiKey(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_API, "").orEmpty().trim()

    fun setApiKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_API, key.trim())
            .apply()
    }

    fun getModel(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODEL, DEFAULT_TEXT_MODEL)
            .orEmpty()
            .ifBlank { DEFAULT_TEXT_MODEL }

    fun setModel(context: Context, model: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODEL, model.trim().ifBlank { DEFAULT_TEXT_MODEL })
            .apply()
    }

    fun getVisionModel(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VISION_MODEL, DEFAULT_VISION_MODEL)
            .orEmpty()
            .ifBlank { DEFAULT_VISION_MODEL }

    fun setVisionModel(context: Context, model: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_VISION_MODEL, model.trim().ifBlank { DEFAULT_VISION_MODEL })
            .apply()
    }

    fun getCachedTextModels(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_TEXT_MODELS, "").orEmpty()
        val list = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        return if (list.isNotEmpty()) list else FALLBACK_TEXT_MODELS
    }

    fun getCachedVisionModels(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_VISION_MODELS, "").orEmpty()
        val list = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        return if (list.isNotEmpty()) list else FALLBACK_VISION_MODELS
    }

    fun isModelCacheStale(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val updatedAt = prefs.getLong(KEY_MODELS_UPDATED_AT, 0L)
        val hasCache = !prefs.getString(KEY_CACHED_TEXT_MODELS, "").isNullOrBlank()
        return !hasCache || (System.currentTimeMillis() - updatedAt) > CACHE_TTL_MS
    }

    /**
     * Fetches the live NVIDIA NIM model catalog from `/v1/models`, filters out non-chat and
     * old/EOL models, sorts newest flagship models first, and caches the result locally.
     */
    suspend fun refreshModels(context: Context): Pair<List<String>, List<String>> = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        val conn = (URL(MODELS_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IOException("Could not fetch models (HTTP $code)")
            }
            val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
            val allIds = ArrayList<String>(data.length())
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id")?.trim().orEmpty()
                if (id.isNotEmpty()) allIds.add(id)
            }

            val filtered = allIds
                .distinct()
                .filter { isActiveChatModel(it) }
                .sortedWith(compareBy<String>({ modelPriority(it) }, { it.lowercase() }))

            val vision = filtered.filter { isVisionModel(it) }
            val textModels = if (filtered.isNotEmpty()) filtered else FALLBACK_TEXT_MODELS
            val visionModels = if (vision.isNotEmpty()) vision else FALLBACK_VISION_MODELS

            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_CACHED_TEXT_MODELS, textModels.joinToString("\n"))
                .putString(KEY_CACHED_VISION_MODELS, visionModels.joinToString("\n"))
                .putLong(KEY_MODELS_UPDATED_AT, System.currentTimeMillis())
                .apply()

            // Auto-switch if current model was removed/EOL
            val curText = getModel(context)
            if (curText !in textModels && textModels.isNotEmpty()) {
                setModel(context, textModels.first())
            }
            val curVision = getVisionModel(context)
            if (curVision !in visionModels && visionModels.isNotEmpty()) {
                setVisionModel(context, visionModels.first())
            }

            textModels to visionModels
        } finally {
            conn.disconnect()
        }
    }

    fun isVisionModel(id: String): Boolean {
        val s = id.lowercase()
        return s.contains("vision") ||
            s.contains("-vl") ||
            s.contains("vl-") ||
            s.contains("vlm") ||
            s.contains("multimodal") ||
            s.contains("llama-4") ||
            s.contains("gemma-3") ||
            s.contains("pixtral") ||
            s.contains("kimi-k2.5") ||
            s.contains("mistral-small-3.1")
    }

    private fun isActiveChatModel(id: String): Boolean {
        val s = id.lowercase()
        val nonChat = listOf(
            "embed", "rerank", "guard", "reward", "shield", "safety",
            "whisper", "parakeet", "canary", "tts", "asr", "audio", "speech", "riva",
            "flux", "sdxl", "stable-diffusion", "sd3", "cosmos", "trellis", "edify", "imagen",
            "parse", "ocr", "bge-", "e5-", "nvclip", "clip", "deplot", "paligemma", "kosmos",
            "fuyu", "neva", "vila", "gliner", "retriever", "qa-mistral", "starcode",
        )
        if (nonChat.any { s.contains(it) }) return false

        val eol = listOf(
            "llama2", "llama-2", "llama3-8b", "llama3-70b", "llama-3-8b", "llama-3-70b",
            "llama-3.1-8b", "llama-3.1-70b", "codellama",
            "mistral-7b", "mixtral-8x7b", "mixtral-8x22b",
            "gemma-2b", "gemma-7b", "gemma-2-", "codegemma",
            "phi-2", "phi-3-mini", "phi-3-small", "phi-3-medium",
            "qwen2-", "qwen1", "yi-", "solar-", "arctic", "dbrx", "jamba-1.5-mini",
            "nemotron-4-", "nemotron-mini", "granite-3.0", "granite-20b", "granite-8b",
        )
        if (eol.any { s.contains(it) }) return false

        return true
    }

    private fun modelPriority(id: String): Int {
        val s = id.lowercase()
        return when {
            s.contains("llama-4-maverick") -> 0
            s.contains("llama-4-scout") -> 1
            s.contains("deepseek-v3.2") || s.contains("deepseek-v3.1") -> 2
            s.contains("deepseek-r1") -> 3
            s.contains("qwen3") -> 4
            s.contains("kimi-k2.5") -> 5
            s.contains("kimi") -> 6
            s.contains("gpt-oss") -> 7
            s.contains("nemotron-ultra") || s.contains("nemotron-super") -> 8
            s.contains("gemma-3-27b") -> 9
            s.contains("gemma-3") -> 10
            s.contains("phi-4-multimodal") -> 11
            s.contains("qwen2.5-vl") -> 12
            s.contains("llama-3.3-70b") -> 13
            s.contains("mistral-large") || s.contains("pixtral") -> 14
            else -> 20
        }
    }

    /**
     * Sends a multi-turn conversation (and optional image on the latest user turn)
     * to NVIDIA NIM and returns the assistant reply text.
     */
    suspend fun chat(
        context: Context,
        history: List<AiMessage>,
        image: Bitmap? = null,
    ): String = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        if (apiKey.isEmpty()) {
            throw IOException("Missing NVIDIA API key. Tap Settings (sliders icon) and paste your free nvapi-... key from build.nvidia.com.")
        }

        val currentModel = getModel(context)
        val model = if (image != null) {
            if (isVisionModel(currentModel)) currentModel else getVisionModel(context)
        } else {
            currentModel
        }

        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
            history.forEachIndexed { idx, m ->
                val isLastUser = m.isUser && idx == history.lastIndex
                if (isLastUser && image != null) {
                    val b64 = bitmapToBase64Jpeg(image)
                    val contentArr = JSONArray()
                        .put(JSONObject().put("type", "text").put("text", m.text.ifBlank { "Solve or explain what is shown in this image." }))
                        .put(
                            JSONObject()
                                .put("type", "image_url")
                                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
                        )
                    put(JSONObject().put("role", "user").put("content", contentArr))
                } else {
                    put(JSONObject().put("role", if (m.isUser) "user" else "assistant").put("content", m.text))
                }
            }
        }

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.3)
            .put("max_tokens", 2048)
            .put("stream", false)

        val conn = (URL(CHAT_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }

        try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val errMsg = runCatching {
                    val o = JSONObject(body)
                    o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: o.optString("detail").takeIf { it.isNotBlank() }
                        ?: o.optString("title").takeIf { it.isNotBlank() }
                }.getOrNull().orEmpty()
                val hint = when (code) {
                    401 -> "Invalid NVIDIA API key. Check your nvapi-... key in Settings."
                    404 -> "Model '$model' is unavailable. Pick another model from the dropdown."
                    429 -> "Rate limit reached on NVIDIA free tier. Wait a moment and retry."
                    else -> errMsg.ifBlank { "HTTP $code from NVIDIA AI" }
                }
                throw IOException(hint)
            }

            val root = JSONObject(body)
            val choices = root.optJSONArray("choices")
            val msgObj = choices?.optJSONObject(0)?.optJSONObject("message")
            val content = extractMessageContent(msgObj)
            if (content.isEmpty()) throw IOException("Empty response from NVIDIA AI (model: $model). Try another model from the dropdown.")
            content
        } finally {
            conn.disconnect()
        }
    }

    private fun extractMessageContent(msgObj: JSONObject?): String {
        if (msgObj == null) return ""
        val raw = if (!msgObj.isNull("content")) msgObj.opt("content") else null
        val fromContent = when (raw) {
            is String -> raw.trim()
            is JSONArray -> buildString {
                for (i in 0 until raw.length()) {
                    val part = raw.optJSONObject(i)
                    val t = part?.optString("text")?.takeIf { !part.isNull("text") }.orEmpty()
                    if (t.isNotBlank()) {
                        if (isNotEmpty()) append('\n')
                        append(t)
                    }
                }
            }.trim()
            else -> ""
        }
        if (fromContent.isNotEmpty() && fromContent != "null") return fromContent
        val reasoning = if (!msgObj.isNull("reasoning_content")) msgObj.optString("reasoning_content").trim() else ""
        return if (reasoning != "null") reasoning else ""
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
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
