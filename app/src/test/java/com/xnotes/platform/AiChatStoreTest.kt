package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatStoreTest {

    @Test
    fun chats_comeBackAsTheyWere() {
        val chats = listOf(
            AiChatSession(
                id = "a", title = "Integrals \"by parts\"", timestampMs = 1_766_400_000_000,
                messages = listOf(
                    AiMessage(isUser = true, text = "∫x·eˣ dx\nshow steps", hasImage = true),
                    AiMessage(isUser = false, text = "$$(x-1)e^x + C$$", thinking = "by parts", thinkingSeconds = 4),
                ),
            ),
            AiChatSession(id = "b", title = "മലയാളം", timestampMs = 5, messages = listOf(AiMessage(isUser = true, text = "hi"))),
        )
        assertEquals(chats, AiChatStore.parse(AiChatStore.serialize(chats)))
    }

    @Test
    fun anEntryThatIsNotAChat_doesNotLoseTheOthers() {
        val read = AiChatStore.parse("""[null, 3, {"id":"x","title":"Kept","messages":[{"isUser":true,"text":"q"}, null]}, {"title":"No messages"}]""")
        assertEquals(listOf("Kept", "No messages"), read.map { it.title })
        assertEquals(listOf(AiMessage(isUser = true, text = "q")), read.first().messages)
        assertTrue(read.last().id.isNotEmpty())
    }

    @Test
    fun aFileCutShort_isReportedSoItCanBeSetAside() {
        val whole = AiChatStore.serialize(listOf(AiChatSession(id = "a", title = "t", messages = listOf(AiMessage(true, "q")))))
        assertThrows(org.json.JSONException::class.java) { AiChatStore.parse(whole.dropLast(10)) }
    }
}
