package com.avesdrop.yt

import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

private class HttpDownloader : Downloader() {
    private val client = OkHttpClient()

    /** Drop connections opened through the previous VPN server. */
    fun reset() {
        client.connectionPool.evictAll()
    }

    override fun execute(request: Request): Response {
        val method = request.httpMethod()
        val data = request.dataToSend()
        val body = data?.toRequestBody() ?: if (method == "POST") ByteArray(0).toRequestBody() else null
        val builder = okhttp3.Request.Builder().url(request.url()).method(method, body)
            .header("User-Agent", USER_AGENT)
        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }
        client.newCall(builder.build()).execute().use {
            if (it.code == 429) throw ReCaptchaException("YouTube is rate limiting this IP", request.url())
            return Response(it.code, it.message, it.headers.toMultimap(), it.body?.string(), it.request.url.toString())
        }
    }
}

/** All calls block; run them off the main thread. */
object Engine {
    private val downloader = HttpDownloader()

    init { NewPipe.init(downloader) }

    fun reset() = downloader.reset()

    fun text(url: String): String = downloader.get(url).responseBody()

    /** The engine has no @handle, so read it from the channel's web page. Null if that fails. */
    fun handle(channelUrl: String): String? = runCatching {
        val page = downloader.get(channelUrl, mapOf("Cookie" to listOf("SOCS=CAI"))).responseBody()
        Regex("\"vanityChannelUrl\":\"https?://www\\.youtube\\.com/(@[^\"]+)\"").find(page)?.groupValues?.get(1)
    }.getOrNull()

    fun suggest(query: String): List<String> = ServiceList.YouTube.suggestionExtractor.suggestionList(query)

    /** One page of results and the next page's handle. [type] is "all", "videos", "channels" or "playlists". */
    fun search(query: String, type: String, page: Page?): Pair<List<InfoItem>, Page?> {
        val extractor = ServiceList.YouTube.getSearchExtractor(query, listOf(type), "")
        val result = if (page == null) { extractor.fetchPage(); extractor.initialPage } else extractor.getPage(page)
        return result.items to result.nextPage
    }

    fun video(url: String): StreamInfo = StreamInfo.getInfo(ServiceList.YouTube, url)
}

private const val CHANNELS_FILTER = "channels"

fun Engine.searchChannels(query: String): List<ChannelInfoItem> {
    val extractor = ServiceList.YouTube.getSearchExtractor(query, listOf(CHANNELS_FILTER), "")
    extractor.fetchPage()
    return extractor.initialPage.items.filterIsInstance<ChannelInfoItem>()
}

/** First page of a channel's Shorts tab; empty when it has none. */
fun Engine.shorts(channelUrl: String) = tab(channelUrl, ChannelTabs.SHORTS)
fun Engine.uploads(channelUrl: String) = tab(channelUrl, ChannelTabs.VIDEOS)
fun Engine.comments(url: String): List<CommentsInfoItem> = CommentsInfo.getInfo(ServiceList.YouTube, url).relatedItems

fun Engine.commentCount(url: String): Long = CommentsInfo.getInfo(ServiceList.YouTube, url).commentsCount.toLong()

fun Engine.channel(url: String): ChannelInfo = ChannelInfo.getInfo(ServiceList.YouTube, url)

/** Items of one channel tab, whatever their kind. */
fun Engine.channelTab(info: ChannelInfo, filter: String): List<InfoItem> {
    val tab = info.tabs.firstOrNull { filter in it.contentFilters } ?: return emptyList()
    return ChannelTabInfo.getInfo(ServiceList.YouTube, tab).relatedItems
}

fun Engine.playlist(url: String): List<StreamInfoItem> = PlaylistInfo.getInfo(ServiceList.YouTube, url).relatedItems

fun Engine.replies(url: String, page: Page): Pair<List<CommentsInfoItem>, Page?> =
    CommentsInfo.getMoreItems(ServiceList.YouTube, url, page).let { it.items to it.nextPage }

private fun tab(channelUrl: String, filter: String): List<StreamInfoItem> {
    val tab = ChannelInfo.getInfo(ServiceList.YouTube, channelUrl).tabs
        .firstOrNull { filter in it.contentFilters } ?: return emptyList()
    return ChannelTabInfo.getInfo(ServiceList.YouTube, tab).relatedItems.filterIsInstance<StreamInfoItem>()
}
