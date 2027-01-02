package com.avesdrop.yt

import android.content.Context
import androidx.compose.runtime.*

/** A queue entry. A non-null [list] marks a playlist that was played earlier. */
data class Queued(val url: String, val title: String = "", val auto: Boolean = false, val list: PlaylistRef? = null)

/** A local playlist (url is its name) or a YouTube one. */
data class PlaylistRef(val url: String, val name: String, val local: Boolean)

/** Lives until the app is fully closed. */
object Queue {
    var items by mutableStateOf(emptyList<Queued>()); private set
    var index by mutableIntStateOf(-1); private set
    var moves by mutableIntStateOf(0); private set
    private var saved: Pair<List<Queued>, Int>? = null
    private var playlistAutoplay by mutableStateOf(true)
    /** Set to show a playlist screen. */
    var requested by mutableStateOf<PlaylistRef?>(null)
    val current get() = items.getOrNull(index)
    val inPlaylist get() = saved != null

    /** A video chosen outside the queue. */
    fun open(url: String) {
        if (current?.url == url) return
        close()
        val kept = items.filterIndexed { i, it -> i <= index || !it.auto }.toMutableList()
        kept.add(index + 1, Queued(url))
        items = kept
        index++
    }

    /** Temporarily replaces the queue with a playlist's order. */
    fun playlist(ref: PlaylistRef, videos: List<Queued>, start: String) {
        close()
        val marker = Queued("", "Playlist: ${ref.name}", list = ref)
        val base = items.toMutableList().apply { add(index + 1, marker) }
        saved = base to index + 1
        items = videos
        index = videos.indexOfFirst { it.url == start }.coerceAtLeast(0)
        playlistAutoplay = true
    }

    fun close() {
        saved?.let { items = it.first; index = it.second; saved = null }
    }

    fun step(by: Int) {
        var i = index + by
        while (items.getOrNull(i)?.list != null) i += by
        if (i in items.indices) { index = i; moves++ }
    }

    fun jump(i: Int) { index = i; moves++ }

    fun add(url: String, title: String) {
        val first = items.withIndex().firstOrNull { it.index > index && it.value.auto }?.index ?: items.size
        items = items.toMutableList().apply { add(first, Queued(url, title)) }
    }

    /** Fills in the title, and tops up with related videos when nothing is waiting. */
    fun loaded(url: String, title: String, related: List<Pair<String, String>>) {
        items = items.map { if (it.url == url) it.copy(title = title) else it }
        if (!inPlaylist && current?.url == url && index == items.lastIndex) {
            val known = items.map { it.url }.toSet()
            items = items + related.filter { it.first !in known }.take(10).map { Queued(it.first, it.second, auto = true) }
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private var chosen by mutableStateOf<Boolean?>(null)
    fun autoplay(context: Context) =
        if (inPlaylist) playlistAutoplay else chosen ?: prefs(context).getBoolean("autoplay", false)

    fun setAutoplay(context: Context, on: Boolean) {
        if (inPlaylist) playlistAutoplay = on
        else { chosen = on; prefs(context).edit().putBoolean("autoplay", on).apply() }
    }
}
