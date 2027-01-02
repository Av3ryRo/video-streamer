@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.avesdrop.yt

import android.app.Activity
import android.content.Context
import android.view.WindowInsetsController
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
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
    private fun read(key: String) = prefs.getStringSet(key, emptySet()).orEmpty().toSet()
    private fun write(key: String, value: Set<String>) = prefs.edit().putStringSet(key, value).apply()
    private fun writeMap(key: String, value: Map<String, String>) = write(key, value.map { "${it.key}\t${it.value}" }.toSet())
    fun add(url: String, name: String) = writeMap("creators", creators() + (url to name))
    fun remove(url: String) = writeMap("creators", creators() - url)

    /** Video url to "l" (replayed), "w" (watched) or "s" (skipped). Older builds only kept "seen". */
    fun status(): Map<String, String> = read("seen").associateWith { "w" } +
        read("status").associate { it.substringBefore('\t') to it.substringAfter('\t') }

    fun score(creator: String) = prefs.getFloat("score:$creator", 0f)
    fun adjust(creator: String, delta: Float) =
        prefs.edit().putFloat("score:$creator", (score(creator) * 0.95f + delta).coerceIn(-4f, 4f)).apply()

    fun watched(creator: String, url: String, playedMs: Long, seconds: Long) {
        if (playedMs < 1_500) return // swiped straight past: still unseen
        val ratio = if (seconds > 0) playedMs / (seconds * 1000f) else 0f
        val (code, delta) = when {
            ratio >= 1.5f -> "l" to 0.5f
            ratio >= 0.8f -> "w" to 0.3f
            playedMs < 4_000 && ratio < 0.5f -> "s" to -0.3f
            else -> "w" to 0f
        }
        writeMap("status", status() + (url to code))
        adjust(creator, delta)
    }

    fun reset() {
        val edit = prefs.edit().remove("seen").remove("status")
        prefs.all.keys.filter { it.startsWith("score:") }.forEach { edit.remove(it) }
        edit.apply()
    }
}

private typealias Short_ = Pair<String, StreamInfoItem>

/** Favoured creators come up more often; one rewatch follows every five new Shorts. */
private fun mix(perCreator: Map<String, List<StreamInfoItem>>, store: Store): List<Short_> {
    val status = store.status()
    val fresh = perCreator.mapValues { (_, list) -> ArrayDeque(list.filter { it.url !in status }) }
    val all = perCreator.flatMap { (creator, list) -> list.map { creator to it } }
    // Replayed ones first, then other watched ones; skipped ones never return.
    val old = (all.filter { status[it.second.url] == "l" }.shuffled() +
        all.filter { status[it.second.url] == "w" }.shuffled()).toMutableList()
    val result = mutableListOf<Short_>()
    var newInRow = 0
    while (true) {
        val last = result.lastOrNull()?.first
        val waiting = fresh.filterValues { it.isNotEmpty() }.keys
        if (waiting.isEmpty() && old.isEmpty()) break
        if (old.isNotEmpty() && (newInRow >= 5 || waiting.isEmpty())) {
            val i = old.indexOfFirst { it.first != last }.coerceAtLeast(0)
            result += old.removeAt(i)
            newInRow = 0
        } else {
            val choices = waiting.filter { it != last }.ifEmpty { waiting.toList() }
            val weights = choices.map { kotlin.math.exp(store.score(it) * 0.5f) }
            var pick = kotlin.random.Random.nextFloat() * weights.sum()
            var i = 0
            while (i < choices.lastIndex && pick >= weights[i]) { pick -= weights[i]; i++ }
            result += choices[i] to fresh.getValue(choices[i]).removeFirst()
            newInRow++
        }
    }
    return result
}

@Composable
fun ShortsScreen(menu: () -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val store = remember { Store(context) }
    var creators by remember { mutableStateOf(store.creators()) }
    var managing by remember { mutableStateOf(creators.isEmpty()) }
    if (managing) {
        Column(Modifier.safeDrawingPadding()) {
            TextButton(onClick = menu) { Text("☰") }
            Creators(creators, onDone = { managing = false }) { url, name ->
                if (name == null) store.remove(url) else store.add(url, name)
                creators = store.creators()
            }
        }
    } else {
        Feed(store, creators.keys.toList(), menu, open) { managing = true }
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
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    Row {
        TextButton(onClick = onDone) { Text("Play feed") }
        TextButton(onClick = { if (confirm) Store(context).reset(); confirm = !confirm }) {
            Text(if (confirm) "Tap again to reset" else "Reset learning")
        }
    }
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
private fun Feed(store: Store, creators: List<String>, menu: () -> Unit, open: (String) -> Unit, manage: () -> Unit) {
    var feed by remember { mutableStateOf<List<Short_>?>(null) }
    var failed by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    val window = (LocalContext.current as Activity).window
    // System bars show while paused and hide while playing.
    DisposableEffect(paused) {
        val bars = window.insetsController
        bars?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val types = android.view.WindowInsets.Type.systemBars()
        if (paused) bars?.show(types) else bars?.hide(types)
        onDispose { bars?.show(android.view.WindowInsets.Type.systemBars()) }
    }
    @Composable
    fun Controls() = Row(Modifier.safeDrawingPadding(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = menu) { Text("☰") }
        TextButton(onClick = manage) { Text("Creators") }
        TextButton(onClick = { paused = false; reload++ }) { Text("Refresh") }
        if (failed > 0) Text("$failed failed")
    }
    val scope = rememberCoroutineScope()
    val cache = remember { mutableMapOf<String, Deferred<Result<StreamInfo>>>() }
    fun stream(url: String) = cache.getOrPut(url) { scope.async(Dispatchers.IO) { runCatching { Engine.video(url) } } }

    LaunchedEffect(reload) {
        feed = null
        val results = withContext(Dispatchers.IO) {
            creators.map { async { runCatching { it to Engine.shorts(it) } } }.awaitAll()
        }
        failed = results.count { it.isFailure }
        feed = mix(results.mapNotNull { it.getOrNull() }.toMap(), store)
    }

    val list = feed
    if (list == null) { Column { Controls(); Text("Loading…", Modifier.padding(16.dp)) }; return }
    if (list.isEmpty()) { Column { Controls(); Text("No Shorts to show", Modifier.padding(16.dp)) }; return }

    val pager = rememberPagerState { list.size }
    LaunchedEffect(pager.settledPage) { paused = false }
    VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
        val (creator, item) = list[page]
        var vote by remember(item.url) { mutableStateOf("") }
        Box(Modifier.fillMaxSize().background(Color.Black).clickable { paused = !paused }) {
            val active = page == pager.settledPage
            AsyncImage(item.thumbnails.lastOrNull()?.url, null, Modifier.fillMaxSize())
            // The next page gets a paused, buffering player so a swipe starts quickly.
            if (active || page == pager.settledPage + 1) {
                var attempt by remember { mutableIntStateOf(0) }
                var result by remember { mutableStateOf<Result<StreamInfo>?>(null) }
                LaunchedEffect(item.url, attempt) { result = stream(item.url).await() }
                LaunchedEffect(active, result) {
                    if (active && result?.isSuccess == true) {
                        list.getOrNull(page + 1)?.let { stream(it.second.url) }
                    }
                }
                val info = result?.getOrNull()
                var sheet by remember { mutableStateOf<String?>(null) }
                if (info != null) sheet?.let { InfoSheet(info, it, open) { sheet = null } }
                if (info != null && active && paused) Row(Modifier.align(Alignment.BottomEnd).padding(bottom = 80.dp)) {
                    listOf("Comments", "Description", "Info").forEach { name ->
                        FilledTonalButton(onClick = { sheet = name }, Modifier.padding(end = 4.dp)) { Text(name) }
                    }
                }
                if (info != null) ShortPlayer(info, active, paused) { store.watched(creator, item.url, it, info.duration) }
                else Column(Modifier.align(Alignment.Center).padding(16.dp)) {
                    Text(result?.exceptionOrNull()?.message ?: "Loading…")
                    if (result != null) Button(onClick = {
                        cache.remove(item.url); result = null; attempt++
                    }) { Text("Retry") }
                }
            }
            if (active && paused) Column(Modifier.align(Alignment.CenterEnd), horizontalAlignment = Alignment.End) {
                listOf("More like this" to 1.5f, "Less like this" to -1.5f).forEach { (label, delta) ->
                    FilledTonalButton(
                        onClick = { vote = label; store.adjust(creator, delta) },
                        enabled = vote.isEmpty(),
                        modifier = Modifier.padding(4.dp),
                    ) { Text(if (vote == label) "✓ $label" else label) }
                }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                Text(item.uploaderName.orEmpty().ifBlank { store.creators()[creator].orEmpty() }, style = MaterialTheme.typography.labelLarge)
                Text(item.name, maxLines = 2)
            }
            if (active && paused) Controls()
        }
    }
}

@Composable
private fun ShortPlayer(info: StreamInfo, active: Boolean, paused: Boolean, onWatched: (Long) -> Unit) {
    val report by rememberUpdatedState(onWatched)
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

    // Adds up real playing time, including replays, and reports it on leaving this Short.
    LaunchedEffect(player, active) {
        if (!active) return@LaunchedEffect
        var played = 0L
        try {
            while (true) {
                delay(250)
                if (player.isPlaying) played += 250
            }
        } finally {
            report(played)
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
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (active && !paused) player.play() }
    LaunchedEffect(player, active, paused) {
        player.playWhenReady = active && !paused
        if (!active) player.seekTo(0)
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            // Inflated from XML because only XML can select a TextureView.
            factory = {
                (LayoutInflater.from(it).inflate(R.layout.short_player, null) as PlayerView)
                    .apply { keepScreenOn = true; isClickable = false }
            },
            update = { it.player = player },
            modifier = Modifier.fillMaxSize(),
        )
        if (paused) Text("$timing, frozen ${frozen / 1000.0}s, dropped $dropped", Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(top = 56.dp, end = 8.dp), style = MaterialTheme.typography.labelSmall)
        if (failure.isNotEmpty() || options.isEmpty()) Text("Can't play this one $failure", Modifier.align(Alignment.Center))
    }
}
