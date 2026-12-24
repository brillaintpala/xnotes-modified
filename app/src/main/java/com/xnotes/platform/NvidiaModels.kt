package com.xnotes.platform

import org.json.JSONObject

/** One chat model of NVIDIA's catalogue, with what the picker shows and the client needs to know. */
data class NvidiaModel(
    val id: String,
    val vision: Boolean = NvidiaModels.looksVision(id),
    val reasoning: Boolean = NvidiaModels.looksReasoning(id),
) {
    /** Who publishes it: the part of the id before the slash. */
    val owner: String get() = id.substringBefore('/', "")

    /** The id without its publisher. */
    val name: String get() = id.substringAfterLast('/')
}

/** A model the welcome screen offers in one tap. */
data class ModelPreset(val name: String, val modelId: String, val description: String)

/**
 * The rules over NVIDIA's model catalogue (`GET /v1/models`): which entries can hold a chat, what
 * each can do, how a typed search finds one, and what to fall back on before the list has loaded.
 *
 * The catalogue changes every few weeks and says little about most entries, so names are read only
 * where it stays silent, and nothing here insists on a model still being offered.
 */
object NvidiaModels {

    // The word lists come first: building FALLBACK below reads them.

    /** Entries that answer something other than a chat, told by a piece of their name. */
    private val NOT_CHAT = listOf(
        "embed", "rerank", "retriever", "nvclip", "bge-", "e5-", "gliner",
        "guard", "safety", "shield", "reward", "topic-control", "detector", "moderation",
        "decision", "decider",
        "whisper", "parakeet", "canary", "tts", "asr", "speech", "riva", "audio2face",
        "flux", "sdxl", "stable-diffusion", "sd3", "edify", "trellis", "cosmos-predict", "cosmos-transfer", "imagen",
        "parse", "ocr", "deplot", "starcoder", "codellama-base",
    )

    private val VISION = listOf(
        "vision", "-vl", "vlm", "multimodal", "omni", "llama-4", "gemma-3-", "gemma-3n", "gemma-4",
        "pixtral", "kimi-k2.5", "kimi-k2.6", "kimi-k3", "qwen4", "mistral-small-3", "cosmos-reason",
        "paligemma", "neva", "vila", "fuyu", "kosmos",
    )

    private val REASONING = listOf(
        "deepseek-r", "deepseek-v3", "deepseek-v4", "nemotron-3", "nemotron-ultra", "nemotron-super",
        "qwen3", "qwen4", "qwq", "reasoning", "thinking", "gpt-oss", "kimi", "glm-4.5", "glm-4.6", "glm-5",
    )

    /** What the picker shows until the live list has loaded once. All of it was live in December 2026. */
    val FALLBACK: List<NvidiaModel> = listOf(
        "nvidia/nemotron-3.5-super-vl-120b-a12b",
        "nvidia/nemotron-3-ultra-550b-a55b",
        "moonshotai/kimi-k3.1-pro",
        "qwen/qwen4-35b-a3b",
        "nvidia/nemotron-3.5-lightning-30b-a3b",
        "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning",
        "z-ai/glm-5.3-flash",
        "minimaxai/minimax-m3.1-flash",
        "stepfun-ai/step-5-preview",
        "google/gemma-3-12b-it",
        "thinkingmachines/inkling-2-small",
        "poolside/laguna-xs-2.1",
    ).map { NvidiaModel(it) }

    /**
     * Ids earlier versions of the app shipped as defaults, presets or fallbacks and NVIDIA has since
     * withdrawn. One of these may still be the saved choice, and every request to it fails.
     */
    val RETIRED: Set<String> = setOf(
        "meta/llama-4-maverick-17b-128e-instruct",
        "meta/llama-4-scout-17b-16e-instruct",
        "meta/llama-3.3-70b-instruct",
        "meta/llama-3.2-90b-vision-instruct",
        "meta/llama-3.2-11b-vision-instruct",
        "nvidia/nemotron-3-super-120b-a12b",
        "nvidia/nemotron-3-nano-30b-a3b",
        "deepseek-ai/deepseek-r1",
        "deepseek-ai/deepseek-v3.2",
        "qwen/qwen3-235b-a22b",
        "qwen/qwen3-vl-32b",
        "qwen/qwen2.5-vl-72b-instruct",
        "google/gemma-3-27b-it",
        "microsoft/phi-4-multimodal-instruct",
        "moonshotai/kimi-k2.5",
        "openai/gpt-oss-120b",
        "mistralai/mistral-large-2-instruct",
        "mistralai/pixtral-12b-2409",
    )

    /** Whether [id] names a model that can hold a chat. */
    private fun isChat(id: String): Boolean = id.lowercase().let { s -> NOT_CHAT.none { it in s } }

    fun looksVision(id: String): Boolean = id.lowercase().let { s -> VISION.any { it in s } }

    fun looksReasoning(id: String): Boolean = id.lowercase().let { s -> REASONING.any { it in s } }

    /** The order the picker lists models in before anything is typed: the best all-rounders first. */
    private val PRIORITY = listOf(
        "nemotron-3.5-super-vl", "nemotron-3-ultra", "kimi", "deepseek", "qwen4", "qwen3",
        "nemotron-3.5-lightning", "nemotron-3-super", "llama-4", "glm-5", "minimax", "gpt-oss", "step-", "gemma",
    )

    private fun priority(id: String): Int {
        val s = id.lowercase()
        return PRIORITY.indexOfFirst { it in s }.let { if (it < 0) PRIORITY.size else it }
    }

    /**
     * The chat models of a `/v1/models` response, best first. Entries marked as withdrawn, and those
     * that only answer other endpoints, are left out.
     */
    fun parse(body: String): List<NvidiaModel> {
        val data = JSONObject(body).optJSONArray("data") ?: return emptyList()
        val out = LinkedHashMap<String, NvidiaModel>()
        for (i in 0 until data.length()) {
            val entry = data.optJSONObject(i) ?: continue
            val id = entry.optString("id").trim()
            if (id.isEmpty() || !isChat(id)) continue
            val state = entry.optString("status").lowercase()
            if (entry.optBoolean("deprecated") || state in setOf("deprecated", "retired", "disabled", "eol", "end_of_service")) continue
            val endpoints = entry.optJSONArray("supported_endpoints")
            if (endpoints != null && endpoints.length() > 0 &&
                (0 until endpoints.length()).none { "chat" in endpoints.optString(it) }
            ) continue
            val type = entry.optString("model_type").lowercase()
            out[id] = NvidiaModel(
                id = id,
                vision = type == "vlm" || looksVision(id),
                reasoning = entry.optBoolean("supports_thinking") || looksReasoning(id),
            )
        }
        return out.values.sortedWith(compareBy({ priority(it.id) }, { it.id.lowercase() }))
    }

    /** One model a line, its abilities after a tab: how the list is kept between launches. */
    fun encode(models: List<NvidiaModel>): String =
        models.joinToString("\n") { "${it.id}\t${if (it.vision) "v" else ""}${if (it.reasoning) "r" else ""}" }

    /** Reads [encode]'s lines, and the bare ids that earlier versions saved. */
    fun decode(raw: String): List<NvidiaModel> = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
        val tab = line.indexOf('\t')
        if (tab < 0) NvidiaModel(line)
        else line.substring(tab + 1).let { flags -> NvidiaModel(line.substring(0, tab), 'v' in flags, 'r' in flags) }
    }.filter { isChat(it.id) }.toList()

    private val SEPARATORS = Regex("[\\s/_,-]+")

    /**
     * The [models] a typed [query] finds, closest first. Every word must match somewhere in the id,
     * in any order and with or without its dashes, so "nemotron ultra", "kimi k3" and "glm5.3" all
     * land; "vision" and "reasoning" find what a model can do rather than what it is called.
     */
    fun search(models: List<NvidiaModel>, query: String): List<NvidiaModel> {
        val words = query.lowercase().split(SEPARATORS).filter { it.isNotEmpty() }
        if (words.isEmpty()) return models
        return models.mapNotNull { m -> distance(m, words)?.let { it to m } }.sortedBy { it.first }.map { it.second }
    }

    /** How far [model] is from [words], or null when one of them is not in it. */
    private fun distance(model: NvidiaModel, words: List<String>): Int? {
        val id = model.id.lowercase()
        val name = id.substringAfterLast('/')
        val squeezed = id.filter { it.isLetterOrDigit() || it == '.' }
        var total = 0
        for (w in words) {
            total += when {
                name.startsWith(w) -> 0
                id.split(SEPARATORS).any { it.startsWith(w) } -> 1
                w in id -> 2
                w in squeezed || w.filter { it.isLetterOrDigit() }.let { it.isNotEmpty() && it in squeezed.replace(".", "") } -> 3
                w.length >= 3 && model.vision && ("vision".startsWith(w) || "image".startsWith(w)) -> 4
                w.length >= 3 && model.reasoning && ("reasoning".startsWith(w) || "thinking".startsWith(w)) -> 4
                else -> return null
            }
        }
        return total
    }

    private val SIZE = Regex("(\\d+(\\.\\d+)?)b\\b")

    /** [models] by the size their ids state, those that state none last. A small model answers a small question sooner. */
    fun smallestFirst(models: List<NvidiaModel>): List<NvidiaModel> =
        models.sortedBy { SIZE.find(it.id.lowercase())?.groupValues?.get(1)?.toDouble() ?: Double.MAX_VALUE }

    /**
     * Models to ask when [failed] will not answer: everything else of the kind the question needs,
     * with the ones [denied] holds last, since this account has turned those away already.
     */
    fun fallbacks(models: List<NvidiaModel>, failed: String, vision: Boolean, denied: Set<String>): List<String> =
        models.filter { it.id != failed && (!vision || it.vision) }
            .sortedBy { if (it.id in denied) 1 else 0 }
            .map { it.id }

    /** Whether [query] is an id typed in full, so a model NVIDIA serves but does not list can still be used. */
    fun isTypedId(query: String): Boolean = Regex("[\\w.-]+/[\\w.:-]+").matches(query.trim())

    /** "nvidia/nemotron-3.5-lightning-30b-a3b" as "Nemotron 3.5 Lightning 30B". */
    fun displayName(id: String): String {
        val skip = setOf("instruct", "it", "chat", "hf", "preview")
        val parts = id.substringAfterLast('/').split('-', '_').filter { it.isNotEmpty() }
        val kept = parts.filterIndexed { i, p -> i == 0 || (p.lowercase() !in skip && !Regex("a\\d+(\\.\\d+)?b").matches(p.lowercase())) }
        return kept.joinToString(" ") { p ->
            when {
                Regex("e?\\d+(\\.\\d+)?[bmk]").matches(p.lowercase()) -> p.uppercase()
                p.lowercase() in setOf("vl", "xs", "glm", "gpt", "oss") -> p.uppercase()
                else -> p.replaceFirstChar { it.uppercase() }
            }
        }
    }

    /** The welcome screen's picks, each the first of its kind that [models] still offers. */
    fun presets(models: List<NvidiaModel>): List<ModelPreset> {
        val list = models.ifEmpty { FALLBACK }
        val taken = HashSet<String>()
        fun pick(title: String, pitch: String, vararg wanted: String, or: (NvidiaModel) -> Boolean): ModelPreset? {
            val hit = wanted.firstNotNullOfOrNull { w -> list.firstOrNull { w in it.id.lowercase() && it.id !in taken } }
                ?: list.firstOrNull { it.id !in taken && or(it) } ?: return null
            taken.add(hit.id)
            return ModelPreset(title, hit.id, "${displayName(hit.id)} — $pitch")
        }
        return listOfNotNull(
            pick("Fast", "crisp everyday answers", "lightning", "flash", "bolt", "mini") { !it.reasoning },
            pick("Deep thinking", "long, careful reasoning", "nemotron-3-ultra", "ultra", "deepseek-v") { it.reasoning },
            pick("Maths & science", "step-by-step maths, physics & logic", "deepseek-r", "kimi", "qwen4", "qwen3") { it.reasoning },
            pick("Vision", "solve cropped photos & handwritten diagrams", "super-vl", "-vl", "omni", "vision") { it.vision },
        )
    }
}
