@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.avesdrop.yt

import android.content.Context
import android.view.LayoutInflater
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.*
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

private class Store(context: Context) {
    private val prefs = context.getSharedPreferences("shorts", Context.MODE_PRIVATE)
    fun creators(): Map<String, String> = read("creators").associate { it.substringBefore('\t') to it.substringAfter('\t') }
    fun seen(): Set<String> = read("seen")
    private fun read(key: String) = prefs.getStringSet(key, emptySet()).orEmpty().toSet()
    private fun write(key: String, value: Set<String>) = prefs.edit().putStringSet(key, value).apply()
    fun add(url: String, name: String) = write("creators", (creators() + (url to name)).map { "${it.key}\t${it.value}" }.toSet())
    fun remove(url: String) = write("creators", (creators() - url).map { "${it.key}\t${it.value}" }.toSet())
    fun markSeen(url: String) = write("seen", seen() + url)
}

/** Unseen first, creators taking turns, with one rewatch after every five new ones. */
private fun mix(perCreator: List<List<StreamInfoItem>>, seen: Set<String>): List<StreamInfoItem> {
    val queues = perCreator.map { list -> ArrayDeque(list.filter { it.url !in seen }) }.shuffled()
    val fresh = buildList {
        while (queues.any { it.isNotEmpty() }) queues.forEach { q -> q.removeFirstOrNull()?.let { add(it) } }
    }
    val old = ArrayDeque(perCreator.flatten().filter { it.url in seen }.shuffled())
    return buildList {
        fresh.forEachIndexed { i, item ->
            add(item)
            if (i % 5 == 4) old.removeFirstOrNull()?.let { add(it) }
        }
        addAll(old)
    }
}

@Composable
fun ShortsScreen() {
    val context = LocalContext.current
    val store = remember { Store(context) }
    var creators by remember { mutableStateOf(store.creators()) }
    var managing by remember { mutableStateOf(creators.isEmpty()) }
    if (managing) {
        Creators(creators, onDone = { managing = false }) { url, name ->
            if (name == null) store.remove(url) else store.add(url, name)
            creators = store.creators()
        }
    } else {
        Feed(store, creators.keys.toList()) { managing = true }
    }
}

@Composable
private fun Creators(creators: Map<String, String>, onDone: () -> Unit, change: (String, String?) -> Unit) {
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<ChannelInfoItem>()) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it }, Modifier.weight(1f), placeholder = { Text("Find a creator") }, singleLine = true)
        TextButton(onClick = {
            status = "Searching…"
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { Engine.searchChannels(query) } }
                    .onSuccess { found = it; status = if (it.isEmpty()) "No channels found" else "" }
                    .onFailure { status = it.message ?: "Search failed" }
            }
        }) { Text("Search") }
    }
    TextButton(onClick = onDone) { Text("Play feed") }
    if (status.isNotEmpty()) Text(status, Modifier.padding(16.dp))
    LazyColumn(Modifier.fillMaxSize()) {
        items(found) { channel ->
            ListItem(
                headlineContent = { Text(channel.name) },
                trailingContent = {
                    if (channel.url in creators) Text("Added")
                    else TextButton(onClick = { change(channel.url, channel.name) }) { Text("Add") }
                },
            )
        }
        item { Text("Your creators (${creators.size})", Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium) }
        items(creators.toList()) { (url, name) ->
            ListItem(
                headlineContent = { Text(name) },
                trailingContent = { TextButton(onClick = { change(url, null) }) { Text("Remove") } },
            )
        }
    }
}

@Composable
private fun Feed(store: Store, creators: List<String>, manage: () -> Unit) {
    var feed by remember { mutableStateOf<List<StreamInfoItem>?>(null) }
    var failed by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val cache = remember { mutableMapOf<String, Deferred<Result<StreamInfo>>>() }
    fun stream(url: String) = cache.getOrPut(url) { scope.async(Dispatchers.IO) { runCatching { Engine.video(url) } } }

    LaunchedEffect(reload) {
        feed = null
        val results = withContext(Dispatchers.IO) {
            creators.map { async { runCatching { Engine.shorts(it) } } }.awaitAll()
        }
        failed = results.count { it.isFailure }
        feed = mix(results.mapNotNull { it.getOrNull() }, store.seen())
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = manage) { Text("Creators") }
        TextButton(onClick = { reload++ }) { Text("Refresh") }
        if (failed > 0) Text("$failed creator(s) failed to load")
    }
    val list = feed
    if (list == null) { Text("Loading…", Modifier.padding(16.dp)); return }
    if (list.isEmpty()) { Text("No Shorts to show", Modifier.padding(16.dp)); return }

    val pager = rememberPagerState { list.size }
    VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
        val item = list[page]
        Box(Modifier.fillMaxSize()) {
            val active = page == pager.settledPage
            AsyncImage(item.thumbnails.lastOrNull()?.url, null, Modifier.fillMaxSize())
            // The next page gets a paused, buffering player so a swipe starts quickly.
            if (active || page == pager.settledPage + 1) {
                var attempt by remember { mutableIntStateOf(0) }
                var result by remember { mutableStateOf<Result<StreamInfo>?>(null) }
                LaunchedEffect(item.url, attempt) { result = stream(item.url).await() }
                LaunchedEffect(active, result) {
                    if (active && result?.isSuccess == true) {
                        store.markSeen(item.url)
                        list.getOrNull(page + 1)?.let { stream(it.url) }
                    }
                }
                val info = result?.getOrNull()
                if (info != null) ShortPlayer(info, active)
                else Column(Modifier.align(Alignment.Center).padding(16.dp)) {
                    Text(result?.exceptionOrNull()?.message ?: "Loading…")
                    if (result != null) Button(onClick = {
                        cache.remove(item.url); result = null; attempt++
                    }) { Text("Retry") }
                }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                Text(item.uploaderName.orEmpty(), style = MaterialTheme.typography.labelLarge)
                Text(item.name, maxLines = 2)
            }
        }
    }
}

@Composable
private fun ShortPlayer(info: StreamInfo, active: Boolean) {
    var frozen by remember(info) { mutableLongStateOf(0L) }
    var dropped by remember(info) { mutableIntStateOf(0) }
    val started = remember(info) { System.currentTimeMillis() }
    var timing by remember(info) { mutableStateOf("") }
    val context = LocalContext.current
    val options = remember(info) { sources(info, maxSize = 720) }
    var index by remember(info) { mutableIntStateOf(0) }
    var failure by remember(info) { mutableStateOf("") }
    val player = remember(info) {
        ExoPlayer.Builder(context)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 60_000, 500, 1_000).build())
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                // Also caps the HLS backup source at 720p, portrait or landscape.
                trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(1280, 1280).build()
            }
    }

    // Counts any time the playback position stands still, whatever the cause.
    LaunchedEffect(player, active) {
        var last = -1L
        while (active) {
            delay(250)
            val now = player.currentPosition
            if (timing.isNotEmpty() && player.playWhenReady && now == last) frozen += 250
            last = now
            dropped = player.videoDecoderCounters?.droppedBufferCount ?: 0
        }
    }

    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (timing.isEmpty()) timing = "${options[index].first}, picture after ${System.currentTimeMillis() - started} ms"
            }

            override fun onPlayerError(error: PlaybackException) {
                if (index < options.lastIndex) index++ else failure = error.errorCodeName
            }
        })
        onDispose { player.release() }
    }
    LaunchedEffect(player, index) {
        options.getOrNull(index)?.let { player.setMediaSource(it.second); player.prepare() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (active) player.play() }
    LaunchedEffect(player, active) {
        player.playWhenReady = active
        if (!active) player.seekTo(0)
    }

    Box(Modifier.fillMaxSize().clickable { player.playWhenReady = !player.playWhenReady }) {
        AndroidView(
            // Inflated from XML because only XML can select a TextureView.
            factory = {
                (LayoutInflater.from(it).inflate(R.layout.short_player, null) as PlayerView)
                    .apply { keepScreenOn = true; isClickable = false }
            },
            update = { it.player = player },
            modifier = Modifier.fillMaxSize(),
        )
        Text("$timing, frozen ${frozen / 1000.0}s, dropped $dropped", Modifier.align(Alignment.TopEnd).padding(8.dp), style = MaterialTheme.typography.labelSmall)
        if (failure.isNotEmpty() || options.isEmpty()) Text("Can't play this one $failure", Modifier.align(Alignment.Center))
    }
}
