package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatControllerTest {

    private fun asked(text: String) = AiMessage(isUser = true, text = text)
    private fun answered(text: String) = AiMessage(isUser = false, text = text)

    @Test
    fun aDrawnPicture_isDrawnAgain() {
        val chat = listOf(asked("Hello"), answered("Hi"), asked("Generate image: a prism"), answered("Generated image for: **a prism**"))
        assertTrue(asksForPicture(chat, 2))
        assertFalse(asksForPicture(chat, 0))
    }

    @Test
    fun aPictureThatFailed_isDrawnAgain() {
        assertTrue(asksForPicture(listOf(asked("Generate image: a prism")), 0))
        assertTrue(asksForPicture(listOf(asked("Generate image: a prism"), asked("Why did that fail?")), 0))
    }

    @Test
    fun aQuestionAnsweredInWords_staysOne() {
        val chat = listOf(asked("Generate image: is that how I ask for one?"), answered("Press Gen Image instead."))
        assertFalse(asksForPicture(chat, 0))
    }

    @Test
    fun aChat_isSentAsItIs() {
        val chat = listOf(asked("Hello"), answered("Hi"), asked("What is light?"))
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), turns(chat))
    }

    @Test
    fun aQuestionWithoutAnAnswer_goesWithTheNext() {
        val chat = listOf(asked("Hello"), answered("Hi"), asked("What is light?"), asked("And sound?"), asked("Well?"))
        assertEquals(listOf(listOf(0), listOf(1), listOf(2, 3, 4)), turns(chat))
    }

    @Test
    fun aPictureThatFailed_isNotSent() {
        val chat = listOf(asked("Hello"), answered("Hi"), asked("Generate image: a prism"), asked("What is a prism?"))
        assertEquals(listOf(listOf(0), listOf(1), listOf(3)), turns(chat))
    }

    @Test
    fun aDrawnPicture_isSentWithItsAnswer() {
        val chat = listOf(asked("Generate image: a prism"), answered("Generated image for: **a prism**"), asked("What is that?"))
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), turns(chat))
    }

    @Test
    fun anAnswerThatReadsLikeARequest_isSent() {
        val chat = listOf(asked("How do I ask for a picture?"), answered("Generate image: a prism"), asked("Thanks. Why a prism?"))
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), turns(chat))
    }
}
