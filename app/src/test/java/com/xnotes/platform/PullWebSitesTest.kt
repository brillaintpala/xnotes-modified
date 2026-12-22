package com.xnotes.platform

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullWebSitesTest {

    @Test
    fun libraryDomainsAndTheirSubdomains_open() {
        assertTrue(PullWebSites.isBrowseHost("annas-archive.gl"))
        assertTrue(PullWebSites.isBrowseHost("annas-archive.is"))
        assertTrue(PullWebSites.isBrowseHost("software.annas-archive.gl"))
        assertTrue(PullWebSites.isBrowseHost("libgen.li"))
        assertTrue(PullWebSites.isBrowseHost("z-library.sk"))
        assertTrue(PullWebSites.isBrowseHost("sci-hub.ru"))
        assertTrue(PullWebSites.isBrowseHost("randombook.org"))
        assertTrue(PullWebSites.isBrowseHost("library.memoryoftheworld.org"))
        assertTrue(PullWebSites.isBrowseHost("LIBGEN.GL"))
    }

    @Test
    fun downloadServers_openAndSaySo() {
        assertTrue(PullWebSites.isBrowseHost("yqrii5.org"))
        assertTrue(PullWebSites.isDownloadHost("wbsg8v.xyz"))
        assertTrue(PullWebSites.isDownloadHost("cloudflare-ipfs.com"))
        assertFalse(PullWebSites.isDownloadHost("libgen.li"))
    }

    @Test
    fun distractions_refused() {
        assertFalse(PullWebSites.isBrowseHost("www.google.com"))
        assertFalse(PullWebSites.isBrowseHost("youtube.com"))
        assertFalse(PullWebSites.isBrowseHost("m.facebook.com"))
        assertFalse(PullWebSites.isBrowseHost("reddit.com"))
        assertFalse(PullWebSites.isBrowseHost(null))
        assertFalse(PullWebSites.isBrowseHost("libgen.li.example.com"))
    }

    @Test
    fun fileUrls_areDownloadsWhereverTheyLive() {
        assertTrue(PullWebSites.looksLikeDownload("https://yqrii5.org/x/book.pdf"))
        assertTrue(PullWebSites.looksLikeDownload("https://sci-hub.red/10.1000/xyz.pdf"))
        assertTrue(PullWebSites.looksLikeDownload("https://cloudflare-ipfs.com/ipfs/Qm123"))
        assertTrue(PullWebSites.looksLikeDownload("https://libgen.li/get.php?md5=ABC"))
        assertFalse(PullWebSites.looksLikeDownload("https://annas-archive.is/search?q=physics"))
    }

    @Test
    fun blockedMessage_namesTheRefusedHost() {
        assertTrue(PullWebSites.blockedMessage("https://www.google.com/search?q=x").contains("google.com"))
    }
}
