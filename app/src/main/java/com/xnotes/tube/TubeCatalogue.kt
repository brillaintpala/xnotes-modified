package com.xnotes.tube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.exceptions.UnsupportedContentInCountryException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException
import java.util.Locale

/** What a search looks for. */
enum class TubeKind(val label: String, internal val filter: String) {
    VIDEOS("Videos", "videos"),
    PLAYLISTS("Playlists", "playlists"),
    CHANNELS("Channels", "channels"),
}

/** A part of a list, and how to fetch the part after it; null once the list has ended. */
class TubePage(val items: List<TubeItem>, val more: (suspend () -> TubePage)?)

/** Why YouTube gave nothing, worded for the status line. */
class TubeException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * YouTube read the way NewPipe reads it, by its extractor: no account, no adverts and no web page.
 * YouTube-ReVanced-Extended's Study build of NewPipe stands on the same library.
 */
object TubeCatalogue {

    private val youtube by lazy {
        val country = Locale.getDefault().country.takeIf { it.length == 2 } ?: "IN"
        NewPipe.init(TubeDownloader, Localization("en", "GB"), ContentCountry(country))
        ServiceList.YouTube
    }

    suspend fun search(query: String, kind: TubeKind): TubePage = read {
        val handler = youtube.searchQHFactory.fromQuery(query, listOf(kind.filter), "")
        val info = SearchInfo.getInfo(youtube, handler)
        if (info.relatedItems.isEmpty()) info.errors.firstOrNull()?.let { throw it }
        page(info.relatedItems, info.nextPage) { SearchInfo.getMoreItems(youtube, handler, it) }
    }

    /** The videos of a playlist, or the uploads of a channel, newest first. */
    suspend fun open(list: TubeList): TubePage = read { if (list.channel) channel(list.url) else playlist(list.url) }

    private fun playlist(url: String): TubePage {
        val info = PlaylistInfo.getInfo(youtube, url)
        return page(info.relatedItems, info.nextPage) { PlaylistInfo.getMoreItems(youtube, url, it) }
    }

    private fun channel(url: String): TubePage {
        val tabs = ChannelInfo.getInfo(youtube, url).tabs
        fun tab(name: String) = tabs.firstOrNull { name in it.contentFilters }
        // A channel that only streams keeps its lessons under Live.
        val tab = tab(ChannelTabs.VIDEOS) ?: tab(ChannelTabs.LIVESTREAMS) ?: return TubePage(emptyList(), null)
        val info = ChannelTabInfo.getInfo(youtube, tab)
        if (info.relatedItems.isEmpty()) info.errors.firstOrNull()?.let { throw it }
        return page(info.relatedItems, info.nextPage) { ChannelTabInfo.getMoreItems(youtube, tab, it) }
    }

    /** What [video] can be played from. The addresses work for about six hours. */
    suspend fun streams(video: TubeVideo): TubeStreams = read {
        val streams = TubeStreams.of(StreamInfo.getInfo(youtube, video.url))
        if (!streams.split && streams.hls == null && streams.whole == null) throw TubeException("YouTube gave nothing to play for this video.")
        streams
    }

    private fun page(items: List<InfoItem>, next: Page?, fetch: (Page) -> InfoItemsPage<out InfoItem>): TubePage {
        val more: (suspend () -> TubePage)? = if (!Page.isValid(next)) null else {
            { read { fetch(next!!).let { page(it.items, it.nextPage, fetch) } } }
        }
        return TubePage(items.mapNotNull(::item), more)
    }

    private fun item(item: InfoItem): TubeItem? = when (item) {
        is StreamInfoItem -> runCatching { youtube.streamLHFactory.getId(item.url) }.getOrNull()?.let { id ->
            val live = item.streamType == StreamType.LIVE_STREAM || item.streamType == StreamType.AUDIO_LIVE_STREAM
            TubeVideo(
                id = id,
                url = item.url,
                title = item.name,
                channel = item.uploaderName.orEmpty(),
                seconds = if (live) 0 else item.duration.coerceAtLeast(0),
                live = live,
                detail = TubeText.line(
                    item.uploaderName,
                    if (item.viewCount >= 0) "${TubeText.count(item.viewCount)} ${if (live) "watching" else "views"}" else null,
                    item.textualUploadDate,
                ),
                thumbnail = item.thumbnails.forList(),
            )
        }
        is PlaylistInfoItem -> TubeList(
            url = item.url,
            title = item.name,
            channel = false,
            detail = TubeText.line("Playlist", item.uploaderName, if (item.streamCount > 0) "${item.streamCount} videos" else null),
            thumbnail = item.thumbnails.forList(),
        )
        is ChannelInfoItem -> TubeList(
            url = item.url,
            title = item.name,
            channel = true,
            detail = TubeText.line("Channel", if (item.subscriberCount > 0) "${TubeText.count(item.subscriberCount)} subscribers" else null),
            thumbnail = item.thumbnails.forList(),
        )
        else -> null
    }

    /** The smallest picture that still looks sharp in a row, or the largest there is. */
    private fun List<Image>.forList(): String? =
        (filter { it.width >= ROW_PX }.minByOrNull { it.width } ?: maxByOrNull { it.width })?.url

    private const val ROW_PX = 320

    private suspend fun <T> read(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: Throwable) { // errors too: the extractor runs scripts of YouTube's, which can overflow the stack
            throw if (e is TubeException) e else TubeException(reason(e), e)
        }
    }

    internal fun reason(e: Throwable): String = when (e) {
        is AgeRestrictedContentException -> "YouTube shows this video only to signed-in adults."
        is PrivateContentException -> "This video is private."
        is PaidContentException, is YoutubeMusicPremiumContentException -> "This video is for paying members only."
        is GeographicRestrictionException, is UnsupportedContentInCountryException -> "This video is not available in your country."
        is AccountTerminatedException -> "YouTube has closed the channel this video was on."
        is SignInConfirmNotBotException, is ReCaptchaException -> "YouTube is limiting this connection. Wait a while, or try another network."
        // The extractor quotes YouTube: Got error UNPLAYABLE: "Video unavailable"
        is ContentNotAvailableException -> "YouTube says: " + (e.message?.substringAfter('"', "")?.substringBeforeLast('"')?.ifBlank { null } ?: "this video is not available")
        is IOException -> "YouTube could not be reached. Check your connection."
        else -> "Study Tube could not read YouTube's answer. YouTube may have changed."
    }
}
