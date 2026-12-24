package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadNamesTest {

    private fun name(header: String?) = DownloadNames.fromDisposition(header)

    @Test fun `no name, no guess`() {
        assertNull(name(null))
        assertNull(name("inline"))
        assertNull(name("attachment; filename=\"\""))
    }

    @Test fun `quoted and bare names`() {
        assertEquals("Waves & Optics; part 2.pdf", name("attachment; filename=\"Waves & Optics; part 2.pdf\"; size=10"))
        assertEquals("a \"b\".pdf", name("attachment; filename=\"a \\\"b\\\".pdf\""))
        assertEquals("notes v2.pdf", name("attachment; filename=notes v2.pdf"))
    }

    @Test fun `the extended form wins, in its own script`() {
        assertEquals("ഗണിതം+1.pdf", name("attachment; filename=\"_.pdf\"; filename*=UTF-8''%E0%B4%97%E0%B4%A3%E0%B4%BF%E0%B4%A4%E0%B4%82+1.pdf"))
        assertEquals("é.pdf", name("attachment; FILENAME*=iso-8859-1'fr'%E9.pdf"))
    }

    @Test fun `text sent as the wrong bytes is put right`() {
        val asSent = String("तरंग.pdf".toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        assertEquals("तरंग.pdf", name("attachment; filename=\"$asSent\""))
        assertEquals("café.pdf", name("attachment; filename=\"café.pdf\""))
        assertEquals("one two.pdf", name("attachment; filename=\"one%20two.pdf\""))
        assertEquals("50% off.pdf", name("attachment; filename=\"50% off.pdf\""))
    }

    @Test fun `a path is only its last part`() = assertEquals("book.pdf", name("attachment; filename=\"C:/shelf/../book.pdf\""))
}
