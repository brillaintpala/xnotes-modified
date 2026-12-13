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

/** OpenAI-compatible client for NVIDIA NIM (https://build.nvidia.com) free tier. */
object NvidiaAiClient {
    private const val ENDPOINT = "https://integrate.api.nvidia.com/v1/chat/completions"
    private const val PREFS = "notepad_nvidia_ai"
    private const val KEY_API = "api_key"
    private const val KEY_MODEL = "text_model"
    private const val KEY_VISION_MODEL = "vision_model"

    const val DEFAULT_TEXT_MODEL = "meta/llama-3.3-70b-instruct"
    const val DEFAULT_VISION_MODEL = "meta/llama-3.2-90b-vision-instruct"

    fun getApiKey(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_API, "")?.trim().orEmpty()

    fun setApiKey(context: Context, key: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_API, key.trim()).apply()
    }

    fun getTextModel(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODEL, DEFAULT_TEXT_MODEL)?.ifBlank { DEFAULT_TEXT_MODEL } ?: DEFAULT_TEXT_MODEL

    fun setTextModel(context: Context, model: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODEL, model.trim().ifEmpty { DEFAULT_TEXT_MODEL }).apply()
    }

    fun getVisionModel(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VISION_MODEL, DEFAULT_VISION_MODEL)?.ifBlank { DEFAULT_VISION_MODEL } ?: DEFAULT_VISION_MODEL

    suspend fun chat(
        context: Context,
        history: List<AiMessage>,
        image: Bitmap? = null,
    ): String = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        if (apiKey.isEmpty()) {
            throw IOException("Missing NVIDIA API key. Tap the key/settings icon above to paste your free nvapi-… key from build.nvidia.com.")
        }

        val useVision = image != null
        val model = if (useVision) getVisionModel(context) else getTextModel(context)

        val msgs = JSONArray().apply {
            put(
                JSONObject()
                    .put("role", "system")
                    .put("content", "You are a concise, accurate study tutor helping with JEE, NEET, KEAM, physics, chemistry, maths, and general notes. Give clear step-by-step solutions.")
            )
            history.forEachIndexed { idx, m ->
                val isLastUser = m.isUser && idx == history.lastIndex
                if (isLastUser && image != null) {
                    val b64 = bitmapToBase64Jpeg(image)
                    val contentArr = JSONArray()
                        .put(JSONObject().put("type", "text").put("text", m.text.ifBlank { "Solve this question step by step." }))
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
            .put("messages", msgs)
            .put("temperature", 0.3)
            .put("max_tokens", 1536)

        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 60_000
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
                    o.optJSONObject("error")?.optString("message") ?: o.optString("detail") ?: o.optString("title")
                }.getOrNull().orEmpty()
                val hint = when (code) {
                    401 -> "Invalid NVIDIA API key. Check your nvapi-… key in settings."
                    403 -> "Access denied for model '$model'."
                    429 -> "Rate limit reached. Wait a few seconds and try again."
                    else -> errMsg.ifEmpty { "NVIDIA API error (HTTP $code)" }
                }
                throw IOException(hint)
            }
            val json = JSONObject(body)
            val choices = json.optJSONArray("choices")
            val content = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content")?.trim().orEmpty()
            if (content.isEmpty()) throw IOException("Empty response from NVIDIA AI.")
            content
        } finally {
            conn.disconnect()
        }
    }

    private fun bitmapToBase64Jpeg(bmp: Bitmap): String {
        val maxDim = 1280
        val scaled = if (bmp.width > maxDim || bmp.height > maxDim) {
            val scale = maxDim.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
        } else {
            bmp
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
