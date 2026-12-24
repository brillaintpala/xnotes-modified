package com.xnotes.tube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TubeStreamsTest {

    private fun picture(quality: Int, width: Int, height: Int) =
        Rendition("$quality", "https://example.org/$quality", "video/mp4", "avc1.4d401f", quality * 1000, 0..700, 701..1200, width, height, 30, quality)

    private fun sound(language: String, voice: Voice, label: String = language) =
        Rendition("140.$language.$voice", "https://example.org/$language", "audio/mp4", "mp4a.40.2", 128_000, 0..700, 701..1200, language = language, label = label, voice = voice)

    private fun streams(pictures: List<Rendition>, sounds: List<Rendition> = listOf(sound("", Voice.ORIGINAL))) =
        TubeStreams(pictures, sounds, hls = null, whole = null, captions = emptyList(), durationMs = 60_000, live = false)

    private val wide = streams(listOf(picture(360, 640, 360), picture(2160, 3840, 2160), picture(1080, 1920, 1080), picture(720, 1280, 720), picture(1080, 1920, 1080)))

    @Test fun `qualities are listed once, best first`() = assertEquals(listOf(2160, 1080, 720, 360), wide.qualities)

    @Test fun `auto ranges over every size up to its limit`() = assertEquals(SizeLimits(0, 0, 1920, 1080), wide.limits(TubeStreams.AUTO))

    @Test fun `a picked quality is that size alone`() {
        assertEquals(SizeLimits(1280, 720, 1280, 720), wide.limits(720))
        assertEquals(SizeLimits(3840, 2160, 3840, 2160), wide.limits(2160))
    }

    @Test fun `a quality the video lacks gives the closest one under it, or else the smallest`() {
        assertEquals(SizeLimits(640, 360, 640, 360), wide.limits(480))
        assertEquals(SizeLimits(640, 360, 640, 360), wide.limits(144))
    }

    @Test fun `a quality is YouTube's name for a size, not its height`() {
        val film = streams(listOf(picture(1080, 1920, 640), picture(720, 1280, 426)))
        assertEquals(SizeLimits(1280, 426, 1280, 426), film.limits(720))
        val upright = streams(listOf(picture(720, 720, 1280), picture(480, 480, 854)))
        assertEquals(SizeLimits(0, 0, 720, 1280), upright.limits(TubeStreams.AUTO))
    }

    @Test fun `sound alone has no sizes to keep to`() = assertNull(streams(emptyList()).limits(720))

    @Test fun `a video in one language has no soundtrack to pick`() {
        assertTrue(wide.languages.isEmpty())
        val described = streams(emptyList(), listOf(sound("en", Voice.DESCRIPTIVE), sound("en", Voice.DUBBED), sound("en", Voice.ORIGINAL)))
        assertTrue(described.languages.isEmpty())
    }

    @Test fun `soundtracks start with the original and go on by name`() {
        val dubbed = streams(
            emptyList(),
            listOf(sound("hi", Voice.DUBBED, "Hindi"), sound("bn", Voice.DUBBED, "Bangla"), sound("en", Voice.DESCRIPTIVE), sound("en", Voice.ORIGINAL, "English original")),
        )
        assertEquals(listOf("en", "bn", "hi"), dubbed.languages.map { it.language })
        assertEquals(Voice.ORIGINAL, dubbed.languages.first().voice)
    }
}
