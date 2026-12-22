package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchClientTest {

    private fun url(template: String) = WebSearchClient.searxngUrl(template, "newton's 2nd law & mass")

    private val query = "newton%27s+2nd+law+%26+mass"

    @Test
    fun placeholder_isReplacedByTheEncodedQuery() {
        assertEquals("https://s.org/search?q=$query&format=json", url("https://s.org/search?q=YOUR_QUERY&format=json"))
        assertEquals("https://s.org/search?q=$query&format=json", url("https://s.org/search?q={query}"))
        assertEquals("https://s.org/search?q=$query&format=json", url("https://s.org/search?q=%s"))
    }

    @Test
    fun templateWithoutPlaceholder_getsTheQueryInItsOwnParameter() {
        assertEquals("https://s.org/search?q=$query&format=json", url("https://s.org/search?q="))
        assertEquals("https://s.org/search?format=json&q=$query", url("https://s.org/search?format=json&q=example"))
        assertEquals("https://s.org/search?q=$query&format=json", url("https://s.org/search"))
        assertEquals("https://s.org/search?lang=en&q=$query&format=json", url("https://s.org/search?lang=en"))
    }

    @Test
    fun sources_areNumberedAsThePromptCitesThem() {
        val hits = listOf(WebSearchHit("One", "https://a.org", "first"), WebSearchHit("Two", "https://b.org", "second"))
        val sources = WebSearchClient.formatSources(hits)
        assertTrue(sources.contains("1. One — https://a.org\n2. Two — https://b.org"))
        val prompt = WebSearchClient.formatForPrompt(WebSearchResponse("Tavily", hits))
        assertTrue(prompt.contains("[1] One") && prompt.contains("[2] Two"))
        assertEquals("", WebSearchClient.formatSources(emptyList()))
    }
}
