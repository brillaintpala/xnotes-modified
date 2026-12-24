package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NvidiaModelsTest {

    /** `GET https://integrate.api.nvidia.com/v1/models` as answered on 22 December 2026, without the fields nothing reads. */
    private val live = """
        {"object":"list","data":[
        {"id":"bigcode/starcoder2-15b"},{"id":"fastino/gliner2-pii"},{"id":"google/gemma-3-12b-it"},{"id":"google/gemma-3-4b-it"},
        {"id":"minimaxai/minimax-m3.1-flash"},
        {"id":"moonshotai/kimi-k3.1-pro","context_window":1048576,"model_type":"vlm","supports_thinking":true,"supports_tools":true},
        {"id":"nvidia/ai-synthetic-video-detector"},{"id":"nvidia/cosmos-reason2-8b"},{"id":"nvidia/embed-qa-4"},
        {"id":"nvidia/ising-calibration-1.5-31b"},{"id":"nvidia/llama-3.1-nemoguard-8b-topic-control"},
        {"id":"nvidia/llama-3.1-nemotron-safety-guard-8b-v3"},{"id":"nvidia/llama-3.2-nemoretriever-1b-vlm-embed-v1"},
        {"id":"nvidia/llama-3.2-nv-embedqa-1b-v1"},{"id":"nvidia/nemotron-3-nano-omni-30b-a3b-reasoning"},
        {"id":"nvidia/nemotron-3-ultra-550b-a55b"},{"id":"nvidia/nemotron-3.5-bolt-e4b"},
        {"supported_endpoints":["/v1/decisions","/v1/systemone"],"id":"nvidia/nemotron-3.5-decision-8b"},
        {"id":"nvidia/nemotron-3.5-embed-1b"},{"id":"nvidia/nemotron-3.5-embed-8b"},{"id":"nvidia/nemotron-3.5-lightning-30b-a3b"},
        {"id":"nvidia/nemotron-3.5-super-vl-120b-a12b"},{"id":"nvidia/nv-embedqa-mistral-7b-v2"},{"id":"nvidia/nvclip"},
        {"id":"nvidia/riva-translate-4b-instruct-v2"},
        {"supported_endpoints":["/v1/decisions","/v1/systemone"],"id":"perplexity-ai/pplx-decider-v1.3"},
        {"id":"poolside/laguna-xs-2.1"},
        {"id":"qwen/qwen4-35b-a3b","context_window":1048576,"model_type":"vlm","supports_thinking":true,"supports_tools":true},
        {"id":"snowflake/arctic-embed-l"},{"id":"stepfun-ai/step-5-preview"},{"id":"thinkingmachines/inkling-2-mini"},
        {"id":"thinkingmachines/inkling-2-small"},{"id":"z-ai/glm-5.3-flash"}]}
    """.trimIndent()

    private val models = NvidiaModels.parse(live)

    private fun found(query: String) = NvidiaModels.search(models, query).map { it.id }

    @Test
    fun liveCatalogue_keepsChatModelsOnlyAndPutsTheBestFirst() {
        val ids = models.map { it.id }
        assertEquals("nvidia/nemotron-3.5-super-vl-120b-a12b", ids.first())
        assertTrue("qwen/qwen4-35b-a3b" in ids)
        assertTrue("thinkingmachines/inkling-2-mini" in ids)
        for (other in listOf("embed", "guard", "decision", "decider", "nvclip", "detector", "starcoder", "gliner", "riva")) {
            assertTrue("$other is not a chat model", ids.none { other in it })
        }
    }

    @Test
    fun whatTheCatalogueSaysOfAModel_comesBeforeItsName() {
        val said = NvidiaModels.parse("""{"data":[{"id":"acme/plain","model_type":"vlm","supports_thinking":true},{"id":"acme/other"}]}""")
        assertTrue(said.first { it.id == "acme/plain" }.vision)
        assertTrue(said.first { it.id == "acme/plain" }.reasoning)
        assertFalse(said.first { it.id == "acme/other" }.vision)
    }

    @Test
    fun withdrawnModels_areLeftOut() {
        val left = NvidiaModels.parse("""{"data":[{"id":"a/one","status":"deprecated"},{"id":"a/two","deprecated":true},{"id":"a/three"}]}""")
        assertEquals(listOf("a/three"), left.map { it.id })
    }

    @Test
    fun aListWithoutModels_isEmptyRatherThanAFailure() {
        assertTrue(NvidiaModels.parse("""{"object":"list"}""").isEmpty())
        assertTrue(NvidiaModels.parse("""{"data":[]}""").isEmpty())
    }

    @Test
    fun search_matchesWordsInAnyOrderAndWithoutDashes() {
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", found("nemotron ultra").first())
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", found("Ultra NEMOTRON").first())
        assertEquals("moonshotai/kimi-k3.1-pro", found("kimi k3").first())
        assertEquals("z-ai/glm-5.3-flash", found("glm5.3").first())
        assertEquals("z-ai/glm-5.3-flash", found("glm53").first())
        assertEquals("qwen/qwen4-35b-a3b", found("  qwen  ").first())
    }

    @Test
    fun search_findsAWholeIdAndAPublisher() {
        assertEquals("nvidia/nemotron-3.5-lightning-30b-a3b", found("nvidia/nemotron-3.5-lightning-30b-a3b").first())
        assertEquals(listOf("google/gemma-3-12b-it", "google/gemma-3-4b-it"), found("google"))
    }

    @Test
    fun search_findsWhatAModelCanDo() {
        val seeing = found("vision")
        assertTrue("qwen/qwen4-35b-a3b" in seeing)
        assertTrue("nvidia/nemotron-3.5-super-vl-120b-a12b" in seeing)
        assertFalse("nvidia/nemotron-3.5-lightning-30b-a3b" in seeing)
        assertTrue("moonshotai/kimi-k3.1-pro" in found("thinking"))
    }

    @Test
    fun search_blankShowsEverythingAndNonsenseNothing() {
        assertEquals(models, NvidiaModels.search(models, "   "))
        assertTrue(found("no such model").isEmpty())
    }

    @Test
    fun savedList_comesBackAsItWasAndOldOnesStillRead() {
        assertEquals(models, NvidiaModels.decode(NvidiaModels.encode(models)))
        assertEquals(listOf("qwen/qwen4-35b-a3b", "a/b"), NvidiaModels.decode("qwen/qwen4-35b-a3b\na/b\nnvidia/nv-embed-v1\n\n").map { it.id })
    }

    @Test
    fun typedId_needsAPublisherAndAName() {
        assertTrue(NvidiaModels.isTypedId(" meta/llama-5-70b-instruct "))
        assertFalse(NvidiaModels.isTypedId("llama"))
        assertFalse(NvidiaModels.isTypedId("meta/llama 5"))
        assertFalse(NvidiaModels.isTypedId("https://build.nvidia.com/meta/llama"))
    }

    @Test
    fun presets_offerFourDifferentModelsThatAreOnTheList() {
        for (list in listOf(models, NvidiaModels.FALLBACK)) {
            val presets = NvidiaModels.presets(list)
            assertEquals(4, presets.size)
            assertEquals(4, presets.map { it.modelId }.toSet().size)
            assertTrue(presets.all { p -> list.any { it.id == p.modelId } })
            assertTrue(list.first { it.id == presets.last().modelId }.vision)
        }
    }

    @Test
    fun builtInList_holdsNothingWithdrawn() {
        val ids = NvidiaModels.FALLBACK.map { it.id }
        assertTrue(ids.none { it in NvidiaModels.RETIRED })
        assertTrue(NvidiaAiClient.DEFAULT_TEXT_MODEL in ids)
        assertTrue(NvidiaModels.FALLBACK.first { it.id == NvidiaAiClient.DEFAULT_VISION_MODEL }.vision)
    }

    @Test
    fun displayName_readsAsAName() {
        assertEquals("Nemotron 3.5 Lightning 30B", NvidiaModels.displayName("nvidia/nemotron-3.5-lightning-30b-a3b"))
        assertEquals("Nemotron 3.5 Super VL 120B", NvidiaModels.displayName("nvidia/nemotron-3.5-super-vl-120b-a12b"))
        assertEquals("GLM 5.3 Flash", NvidiaModels.displayName("z-ai/glm-5.3-flash"))
    }

    @Test fun `small questions go to the smallest models first`() {
        val ids = listOf("nvidia/nemotron-3-ultra-550b-a55b", "poolside/laguna-xs-2.1", "google/gemma-3n-e4b-it", "google/gemma-3-12b-it")
        assertEquals(
            listOf("google/gemma-3n-e4b-it", "google/gemma-3-12b-it", "nvidia/nemotron-3-ultra-550b-a55b", "poolside/laguna-xs-2.1"),
            NvidiaModels.smallestFirst(ids.map { NvidiaModel(it) }).map { it.id },
        )
    }

    @Test
    fun standIns_skipTheFailedAndPutTheDeniedLast() {
        assertEquals(7, models.count { it.vision })
        assertEquals(
            listOf(
                "qwen/qwen4-35b-a3b", "google/gemma-3-12b-it", "google/gemma-3-4b-it", "nvidia/cosmos-reason2-8b",
                "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning", "moonshotai/kimi-k3.1-pro",
            ),
            NvidiaModels.fallbacks(models, "nvidia/nemotron-3.5-super-vl-120b-a12b", vision = true, denied = setOf("moonshotai/kimi-k3.1-pro")),
        )
    }

    @Test
    fun standIns_forAQuestionWithoutAPicture_includeVisionModels() {
        val standIns = NvidiaModels.fallbacks(models, "nvidia/nemotron-3.5-super-vl-120b-a12b", vision = false, denied = emptySet())
        assertTrue("qwen/qwen4-35b-a3b" in standIns)
        assertTrue("google/gemma-3-12b-it" in standIns)
        assertFalse("nvidia/nemotron-3.5-super-vl-120b-a12b" in standIns)
    }
}
