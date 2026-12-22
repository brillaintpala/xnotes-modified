package com.xnotes.tube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionFileTest {

    /** The shape of YouTube's automatic captions: a window, then lines a few words long, each still up when the next begins. */
    private val heard = """
        {"wireMagic":"pb3","pens":[{}],"events":[
          {"tStartMs":0,"dDurationMs":56079,"id":1,"wpWinPosId":1,"wsWinStyleId":1},
          {"tStartMs":80,"dDurationMs":3040,"wWinId":1,"segs":[{"utf8":"For","acAsrConf":0},{"utf8":" today's","tOffsetMs":160},{"utf8":" lesson"}]},
          {"tStartMs":1270,"dDurationMs":1850,"wWinId":1,"aAppend":1,"segs":[{"utf8":"\n"}]},
          {"tStartMs":1280,"dDurationMs":4320,"wWinId":1,"segs":[{"utf8":"we look at waves."}]},
          {"tStartMs":5600,"dDurationMs":2000,"wWinId":1,"segs":[{"utf8":"First,"}]},
          {"tStartMs":9000,"dDurationMs":1500,"wWinId":1,"segs":[{"utf8":"the wave\nequation"}]}
        ]}
    """.trimIndent()

    @Test fun `each line gives way to the next`() = assertEquals(
        listOf(
            Cue(80, 1280, "For today's lesson"),
            Cue(1280, 5600, "we look at waves."),
            Cue(5600, 7600, "First,"),
            Cue(9000, 10500, "the wave equation"),
        ),
        CaptionFile.parse(heard),
    )

    @Test fun `a file without lines is empty`() {
        assertTrue(CaptionFile.parse("""{"wireMagic":"pb3"}""").isEmpty())
        assertTrue(CaptionFile.parse("""{"events":[{"tStartMs":0,"segs":[{"utf8":" \n"}]}]}""").isEmpty())
    }

    @Test fun `short lines are joined up to a sentence's end or a pause`() = assertEquals(
        listOf(
            Cue(80, 5600, "For today's lesson we look at waves."),
            Cue(5600, 7600, "First,"),
            Cue(9000, 10500, "the wave equation"),
        ),
        CaptionFile.join(CaptionFile.parse(heard)),
    )

    @Test fun `joined lines keep to a length that can be read`() {
        val cues = List(40) { Cue(it * 1000L, it * 1000L + 1000, "seven little words said in a row") }
        val joined = CaptionFile.join(cues)
        assertTrue(joined.size < cues.size)
        assertTrue(joined.all { it.text.length <= 91 })
        assertEquals(cues.joinToString(" ") { it.text }, joined.joinToString(" ") { it.text })
    }

    @Test fun `the line on screen is found, and silence has none`() {
        val cues = CaptionFile.parse(heard)
        assertEquals(-1, CaptionFile.at(cues, 0))
        assertEquals(0, CaptionFile.at(cues, 80))
        assertEquals(1, CaptionFile.at(cues, 1280))
        assertEquals(2, CaptionFile.at(cues, 7599))
        assertEquals(-1, CaptionFile.at(cues, 8000))
        assertEquals(3, CaptionFile.at(cues, 10499))
        assertEquals(-1, CaptionFile.at(cues, 60_000))
        assertEquals(-1, CaptionFile.at(emptyList(), 100))
    }

    @Test fun `a model's numbered answer finds its lines again`() {
        assertEquals("1. one\n2. two", CaptionFile.numbered(listOf("one", "two")))
        val answer = "Here is the translation:\n\n1. ഒന്ന്\n 3) മൂന്ന്\n2: രണ്ട് 2.5 m/s\n7. beyond the end"
        assertEquals(listOf("ഒന്ന്", "രണ്ട് 2.5 m/s", "മൂന്ന്", null), CaptionFile.answers(answer, 4))
    }
}
