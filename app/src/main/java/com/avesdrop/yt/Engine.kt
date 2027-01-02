package com.avesdrop.yt

import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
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

/** Anonymous cookies, held in memory only: gone when the app closes. */
private object Cookies {
    private val store = mutableMapOf<String, Cookie>()

    @Synchronized
    fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        cookies.forEach { store["${it.domain}|${it.path}|${it.name}"] = it }
    }

    @Synchronized
    fun loadForRequest(url: HttpUrl): List<Cookie> =
        store.values.filter { it.matches(url) && it.expiresAt > System.currentTimeMillis() }

    @Synchronized
    fun clear() = store.clear()
}

private class HttpDownloader : Downloader() {
    private val client = OkHttpClient()

    /** Forget cookies and drop connections opened through the previous VPN server. */
    fun reset() {
        Cookies.clear()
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
        val url = builder.build().url
        val cookies = request.headers()["Cookie"].orEmpty() +
            Cookies.loadForRequest(url).map { "${it.name}=${it.value}" }
        if (cookies.isNotEmpty()) builder.header("Cookie", cookies.joinToString("; "))
        client.newCall(builder.build()).execute().use {
            Cookies.saveFromResponse(it.request.url, Cookie.parseAll(it.request.url, it.headers))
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

    fun suggest(query: String): List<String> = ServiceList.YouTube.suggestionExtractor.suggestionList(query)

    fun search(query: String): List<StreamInfoItem> {
        val extractor = ServiceList.YouTube.getSearchExtractor(query)
        extractor.fetchPage()
        return extractor.initialPage.items.filterIsInstance<StreamInfoItem>()
    }

    fun video(url: String): StreamInfo = StreamInfo.getInfo(ServiceList.YouTube, url)
}
