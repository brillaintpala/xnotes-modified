package com.xnotes.tube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException

/** The smaller rules of Study Tube: its wording, its gate and the adverts it skips. */
class StudyTubeTest {

    @Test fun `counts are cut short like YouTube's`() {
        assertEquals(
            listOf("0", "999", "1K", "1.9K", "10K", "806K", "999K", "1.2M", "20M", "1.8B"),
            listOf(0L, 999, 1_000, 1_999, 10_400, 806_123, 999_999, 1_234_567, 20_100_000, 1_890_000_000).map(TubeText::count),
        )
    }

    @Test fun `running times drop the hours they do not have`() =
        assertEquals(listOf("0:09", "5:07", "59:59", "1:02:33"), listOf(9L, 307, 3599, 3753).map(TubeText::clock))

    @Test fun `a line leaves out what is not known`() = assertEquals("Khan Academy • 2 years ago", TubeText.line("Khan Academy", null, " ", "2 years ago"))

    @Test fun `a chat model may dress its verdict up`() {
        for (yes in listOf("YES", "yes.", "**Yes**, it is a lecture", "\"YES\"")) assertEquals(yes, StudyGate.Verdict.Lesson, StudyGate.verdict(yes))
        for (no in listOf("NO", "No.", " - no")) assertEquals(no, StudyGate.Verdict.Distraction, StudyGate.verdict(no))
        for (other in listOf("", "Nothing to classify", "I cannot tell", "42")) assertNull(other, StudyGate.verdict(other))
    }

    @Test fun `captions follow the language that is spoken`() {
        fun track(language: String, auto: Boolean = false) = CaptionTrack("https://example.org/$language", language, auto)
        val heard = track("hi", auto = true)
        assertEquals("hi", CaptionFile.original(listOf(track("en"), heard)).language)
        assertEquals(false, CaptionFile.original(listOf(track("en"), heard, track("hi-IN"))).auto)
        assertEquals("en-GB", CaptionFile.original(listOf(track("de"), track("en-GB"))).language)
        assertEquals("de", CaptionFile.original(listOf(track("de"), track("fr"))).language)
    }

    @Test fun `a video's adverts are found among those of its neighbours`() {
        val answer = """
            [{"videoID":"other","segments":[{"category":"sponsor","actionType":"skip","segment":[0,99]}]},
             {"videoID":"mine","hash":"ab","segments":[
               {"category":"selfpromo","actionType":"skip","segment":[95.5,130]},
               {"category":"sponsor","actionType":"skip","segment":[60.25,100]},
               {"category":"sponsor","actionType":"mute","segment":[200,210]},
               {"category":"sponsor","actionType":"skip","segment":[300,300]}]}]
        """.trimIndent()
        assertEquals(listOf(60_250L..130_000L), SponsorSegments.parse(answer, "mine"))
        assertTrue(SponsorSegments.parse(answer, "unmarked").isEmpty())
    }

    @Test fun `SponsorBlock is asked by the start of a hash`() =
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", SponsorSegments.hash("abc"))

    @Test fun `what YouTube refuses is said in words`() {
        assertEquals("YouTube says: Video unavailable", TubeCatalogue.reason(ContentNotAvailableException("Got error UNPLAYABLE: \"Video unavailable\"")))
        assertTrue("signed-in" in TubeCatalogue.reason(AgeRestrictedContentException("x")))
        assertTrue("limiting" in TubeCatalogue.reason(SignInConfirmNotBotException("x")))
        assertTrue("connection" in TubeCatalogue.reason(IOException("timeout")))
        assertTrue("changed" in TubeCatalogue.reason(ParsingException("no such key")))
    }
}
