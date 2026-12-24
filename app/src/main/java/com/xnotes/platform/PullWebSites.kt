package com.xnotes.platform

/**
 * The library sites Pull from Web opens, from the Shadow Library Uptime Monitor
 * (https://open-slum.org/, read 22 December 2026), and the rules that keep the in-app browser on
 * them: the sites may be browsed, their external download servers with them, downloads of any host
 * are taken over by [BackgroundDownloadManager], and everything else — search engines, video,
 * social feeds and other distractions — is refused. Anna's Archive's own mirror annas-archive.is
 * stays listed too: it is where this tab started.
 */
object PullWebSites {

    /** One library and the mirror domains open-slum.org tracks for it. */
    data class Group(val name: String, val domains: List<String>)

    val GROUPS: List<Group> = listOf(
        Group(
            "Anna's Archive",
            listOf(
                "annas-archive.is", "annas-archive.gl", "annas-archive.pk", "annas-archive.gd",
                "software.annas-archive.gl",
            ),
        ),
        Group("Library Genesis", listOf("libgen.bz", "libgen.gl", "libgen.la", "libgen.vg", "libgen.li")),
        Group(
            "Z-Library",
            listOf("z-library.sk", "z-lib.sk", "1lib.sk", "z-lib.gl", "z-lib.gd", "go-to-library.sk", "library-access.sk"),
        ),
        Group(
            "Sci-Hub",
            listOf("sci-hub.ru", "sci-hub.su", "sci-hub.st", "sci-hub.box", "sci-net.xyz", "sci-hub.red"),
        ),
        Group("Randombook", listOf("libgen.pw", "libgen.me", "libgen.xyz", "randombook.org")),
        Group("Other", listOf("welib.org", "fmhy.net", "liber3.eth.limo", "library.memoryoftheworld.org")),
    )

    /**
     * Hosts outside the libraries that carry the files themselves: Anna's Archive's download
     * servers and the IPFS gateways its slow downloads go through. Pages there may be opened;
     * everything else outside the libraries is refused.
     */
    val DOWNLOAD_HOSTS: List<String> = listOf(
        "yqrii5.org", "wbsg8v.xyz", "cloudflare-ipfs.com", "ipfs.io", "gateway.ipfs.org", "dweb.link",
    )

    /** The tab's first page. */
    const val HOME = "https://annas-archive.is/"

    /** Every domain the tab may show, libraries and download servers alike. */
    fun isBrowseHost(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        return (GROUPS.flatMap { it.domains } + DOWNLOAD_HOSTS).any { allowed ->
            h == allowed || h.endsWith(".$allowed")
        }
    }

    /** Whether [host] is one of the download servers, which are not libraries to search in. */
    fun isDownloadHost(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        return DOWNLOAD_HOSTS.any { allowed -> h == allowed || h.endsWith(".$allowed") }
    }

    /** Whether [url] carries a file rather than a page, whatever host serves it. */
    fun looksLikeDownload(url: String): Boolean {
        val lower = url.lowercase().substringBefore('?').substringBefore('#')
        return lower.endsWith(".pdf") ||
            lower.endsWith(".epub") ||
            lower.endsWith(".djvu") ||
            lower.endsWith(".mobi") ||
            lower.endsWith(".azw3") ||
            lower.endsWith(".zip") ||
            lower.endsWith(".txt") ||
            lower.contains("/ipfs/") ||
            lower.contains("/download/") ||
            lower.contains("/d3/") ||
            lower.contains("dl.php") ||
            lower.contains("get.php") ||
            lower.contains("fast_download") ||
            lower.contains("slow_download") ||
            DOI_PATH.containsMatchIn(lower) // Sci-Hub and friends serve a paper at its DOI path
    }

    private val DOI_PATH = Regex("/10\\.\\d{4,9}/\\S+")

    /** What to say when [url] is refused. */
    fun blockedMessage(url: String): String {
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase()
        return if (host != null) "Blocked: $host is not a library or download site."
        else "Blocked: only library and download sites open here."
    }
}
