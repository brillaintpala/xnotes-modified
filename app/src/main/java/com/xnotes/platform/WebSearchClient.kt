package com.xnotes.platform

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class WebSearchHit(
    val title: String,
    val url: String,
    val snippet: String,
)

data class WebSearchResponse(
    val provider: String,
    val hits: List<WebSearchHit>,
    val note: String? = null,
)

/**
 * Grounded web search client for NVIDIA AI:
 * 1. Tries Tavily API first (if user entered a Tavily API key).
 * 2. If Tavily is not configured OR its quota is exhausted (HTTP 402/429/432/error),
 *    falls back to user's SearXNG URL template:
 *    `https://<site>.com/search?q=YOUR_QUERY&format=json`
 *    (with generous timeout since public SearXNG instances can take time to load).
 * 3. With neither set up, or a Tavily quota used up, Tavily's keyless access: a few searches without an account.
 */
object WebSearchClient {
    private const val PREFS = "notepad_web_search"
    private const val KEY_ENABLED = "search_enabled"
    private const val KEY_TAVILY_KEY = "tavily_api_key"
    private const val KEY_SEARXNG_TEMPLATE = "searxng_url_template"
    private const val TAVILY_ENDPOINT = "https://api.tavily.com/search"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getTavilyKey(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TAVILY_KEY, "").orEmpty().trim()

    fun setTavilyKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TAVILY_KEY, key.trim()).apply()
    }

    fun getSearxngTemplate(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SEARXNG_TEMPLATE, "").orEmpty().trim()

    fun setSearxngTemplate(context: Context, template: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SEARXNG_TEMPLATE, template.trim()).apply()
    }

    /** Which service answers the next search, for the status line. */
    fun providerLabel(context: Context): String = when {
        getTavilyKey(context).isNotEmpty() -> "Tavily"
        getSearxngTemplate(context).isNotEmpty() -> "SearXNG"
        else -> "Tavily (no key)"
    }

    suspend fun search(
        context: Context,
        query: String,
        maxResults: Int = 5,
        onStatus: (String) -> Unit = {},
    ): WebSearchResponse = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim().take(300)
        if (cleanQuery.isEmpty()) return@withContext WebSearchResponse("None", emptyList())

        val tavilyKey = getTavilyKey(context)
        val searxTemplate = getSearxngTemplate(context)
        val providers = buildList<Pair<String, suspend () -> List<WebSearchHit>>> {
            if (tavilyKey.isNotEmpty()) add("Tavily" to { searchTavily(tavilyKey, cleanQuery, maxResults) })
            if (searxTemplate.isNotEmpty()) add("SearXNG" to { searchSearxng(searxTemplate, cleanQuery, maxResults) })
            // Someone who set up only a SearXNG site chose where their searches go; nothing else is asked for them.
            if (tavilyKey.isNotEmpty() || searxTemplate.isEmpty()) add("Tavily (no key)" to { searchTavily(null, cleanQuery, maxResults) })
        }
        val failures = ArrayList<String>()
        for ((name, run) in providers) {
            onStatus(if (failures.isEmpty()) "Searching web via $name..." else "${failures.last().take(48)}, trying $name...")
            try {
                val hits = run()
                if (hits.isNotEmpty()) {
                    onStatus("Found ${hits.size} sources via $name")
                    return@withContext WebSearchResponse(name, hits, failures.firstOrNull())
                }
                failures.add("$name found nothing")
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                failures.add(
                    when (e) {
                        is java.net.UnknownHostException -> "$name could not be reached"
                        is java.net.SocketTimeoutException -> "$name took too long"
                        else -> e.message?.take(90) ?: "$name failed"
                    },
                )
            }
        }
        WebSearchResponse("None", emptyList(), failures.distinct().joinToString("; "))
    }

    /** A Tavily search with [apiKey], or as a guest when it is null. */
    private suspend fun searchTavily(apiKey: String?, query: String, maxResults: Int): List<WebSearchHit> {
        val payload = JSONObject()
            .put("query", query)
            .put("search_depth", "basic")
            .put("max_results", maxResults)
            .put("include_answer", false)

        val conn = (URL(TAVILY_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            if (apiKey != null) setRequestProperty("Authorization", "Bearer $apiKey")
            else setRequestProperty("X-Tavily-Access-Mode", "keyless")
        }
        return try {
            conn.droppedOnCancel {
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                when {
                    code == 401 || code == 403 -> throw IOException(if (apiKey != null) "Tavily refused the API key (HTTP $code)" else "Tavily needs an API key here (HTTP $code)")
                    code == 402 || code == 429 || code == 432 || code == 433 ->
                        throw IOException(if (apiKey != null) "Tavily quota used up (HTTP $code)" else "Tavily allows no more searches without a key for now")
                    code !in 200..299 -> throw IOException("Tavily HTTP $code")
                }
                val arr = JSONObject(body).optJSONArray("results") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val title = o.optString("title").trim()
                        val url = o.optString("url").trim()
                        val content = o.optString("content").trim()
                        if (title.isNotEmpty() || content.isNotEmpty()) {
                            add(WebSearchHit(title = title.ifEmpty { url }, url = url, snippet = content.take(400)))
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun searchSearxng(template: String, query: String, maxResults: Int): List<WebSearchHit> {
        val conn = (URL(searxngUrl(template, query)).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 30_000 // SearXNG instances can take time to load
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "NotepadLite")
        }
        return try {
            conn.droppedOnCancel {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code == 403 || (code in 200..299 && !body.trimStart().startsWith("{"))) {
                    throw IOException("This SearXNG site does not allow JSON results")
                }
                if (code !in 200..299) throw IOException("SearXNG HTTP $code")
                val arr = JSONObject(body).optJSONArray("results") ?: JSONArray()
                buildList {
                    for (i in 0 until minOf(arr.length(), maxResults)) {
                        val o = arr.optJSONObject(i) ?: continue
                        val title = o.optString("title").trim()
                        val url = o.optString("url").trim()
                        val content = o.optString("content").trim()
                        if (title.isNotEmpty() || content.isNotEmpty()) {
                            add(WebSearchHit(title = title.ifEmpty { url }, url = url, snippet = content.take(400)))
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** [template] with [query] in it: at its placeholder, else as the value of its q parameter. */
    internal fun searxngUrl(template: String, query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val withQuery = listOf("YOUR_QUERY", "{query}", "%s").firstOrNull { it in template }?.let { template.replace(it, encoded) }
            ?: Regex("([?&]q=)[^&#]*").find(template)?.let { template.replaceRange(it.range, it.groupValues[1] + encoded) }
            ?: (template + (if ("?" in template) "&" else "?") + "q=" + encoded)
        return if ("format=" in withQuery) withQuery else "$withQuery&format=json"
    }

    /** The list a grounded answer ends with, so its [1] and [2] lead somewhere. */
    fun formatSources(hits: List<WebSearchHit>): String =
        if (hits.isEmpty()) "" else hits.withIndex().joinToString("\n", prefix = "\n\n**Sources**\n") { (i, hit) -> "${i + 1}. ${hit.title} — ${hit.url}" }

    fun formatForPrompt(res: WebSearchResponse): String {
        if (res.hits.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("Web Search Results (via ${res.provider}):\n")
        res.hits.forEachIndexed { idx, hit ->
            sb.append("[${idx + 1}] ${hit.title}\nURL: ${hit.url}\n${hit.snippet}\n\n")
        }
        sb.append("Use these verified search results to ground your answer and cite sources as [1], [2], etc. when relevant.")
        return sb.toString()
    }
}
