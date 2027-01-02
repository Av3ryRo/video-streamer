@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.avesdrop.yt

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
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

/** True while a channel, playlist or video page is on top of the Shorts. */
var shortsCovered by mutableStateOf(false)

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

    fun removed(): Map<String, String> = read("removed").associate { it.substringBefore('\t') to it.substringAfter('\t') }
    fun setRemoved(url: String, title: String?) =
        writeMap("removed", if (title == null) removed() - url else removed() + (url to title))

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
    val gone = store.removed().keys
    val fresh = perCreator.mapValues { (_, list) -> ArrayDeque(list.filter { it.url !in status && it.url !in gone }) }
    val all = perCreator.flatMap { (creator, list) -> list.filter { it.url !in gone }.map { creator to it } }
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
fun ShortsScreen(menu: () -> Unit, open: (String) -> Unit, openChannel: (String, String) -> Unit) {
    val context = LocalContext.current
    val store = remember { Store(context) }
    var creators by remember { mutableStateOf(store.creators()) }
    var managing by remember { mutableStateOf(creators.isEmpty()) }
    if (managing) {
        Column(Modifier.safeDrawingPadding()) {
            IconAction(R.drawable.ui_menu, "", menu)
            Creators(creators, onDone = { managing = false }) { url, name ->
                if (name == null) store.remove(url) else store.add(url, name)
                creators = store.creators()
            }
        }
    } else {
        Feed(store, creators.keys.toList(), null, null, menu, open, openChannel) { managing = true }
    }
}

/** Removed Shorts, in list order, starting at the chosen one. Nothing here feeds the algorithm. */
@Composable
fun RemovedShorts(start: String, menu: () -> Unit, open: (String) -> Unit, openChannel: (String, String) -> Unit) {
    val context = LocalContext.current
    Feed(remember { Store(context) }, emptyList(), start, null, menu, open, openChannel) {}
}

/** One channel's Shorts, opened from its grid. Nothing here feeds the algorithm. */
@Composable
fun ChannelShorts(items: List<StreamInfoItem>, channel: String, start: String, menu: () -> Unit, open: (String) -> Unit, openChannel: (String, String) -> Unit) {
    val context = LocalContext.current
    val list = remember(items) { items.map { Entry(it.url, "", it.name, channel, it.thumbnails.lastOrNull()?.url) } }
    Feed(remember { Store(context) }, emptyList(), start, list, menu, open, openChannel) {}
}

fun inAlgorithm(context: Context, url: String) = url in Store(context).creators()

fun toggleAlgorithm(context: Context, url: String, name: String) =
    Store(context).run { if (url in creators()) remove(url) else add(url, name) }

fun removedShorts(context: Context): Map<String, String> = Store(context).removed()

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


private class Entry(val url: String, val creator: String, val title: String, val channel: String, val thumbnail: String?)

fun compact(n: Long) = when {
    n < 0 -> "–"
    n >= 1_000_000 -> "%.1fM".format(n / 1e6)
    n >= 1_000 -> "%.1fk".format(n / 1e3)
    else -> "$n"
}

@Composable
fun IconAction(icon: Int, label: String, click: () -> Unit) {
    Column(Modifier.clickable(onClick = click).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(icon), label, Modifier.size(28.dp))
        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

fun share(context: Context, url: String) = context.startActivity(
    Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null)
)

@Composable
private fun Feed(
    store: Store, creators: List<String>, start: String?, fixed: List<Entry>?, menu: () -> Unit,
    open: (String) -> Unit, openChannel: (String, String) -> Unit, manage: () -> Unit,
) {
    val viewing = start != null
    val viewingRemoved = viewing && fixed == null
    var feed by remember { mutableStateOf<List<Entry>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var failed by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val window = (context as Activity).window
    val cache = remember { mutableMapOf<String, Deferred<Result<StreamInfo>>>() }
    fun stream(url: String) = cache.getOrPut(url) { scope.async(Dispatchers.IO) { runCatching { Engine.video(url) } } }

    // System bars show while paused and hide while playing.
    DisposableEffect(paused, shortsCovered) {
        val bars = window.insetsController
        val types = android.view.WindowInsets.Type.systemBars()
        bars?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (paused || shortsCovered) bars?.show(types) else bars?.hide(types)
        onDispose { bars?.show(types) }
    }
    LaunchedEffect(reload) {
        feed = null
        if (fixed != null) {
            feed = fixed
        } else if (viewingRemoved) {
            feed = store.removed().map { Entry(it.key, "", it.value, "", null) }
        } else {
            val results = withContext(Dispatchers.IO) {
                creators.map { async { runCatching { it to Engine.shorts(it) } } }.awaitAll()
            }
            failed = results.count { it.isFailure }
            val names = store.creators()
            feed = mix(results.mapNotNull { it.getOrNull() }.toMap(), store).map { (creator, item) ->
                Entry(item.url, creator, item.name, names[creator].orEmpty(), item.thumbnails.lastOrNull()?.url)
            }
        }
    }
    val list = feed
    if (list.isNullOrEmpty()) {
        Column(Modifier.safeDrawingPadding()) {
            IconAction(R.drawable.ui_menu, "", menu)
            Text(if (list == null) "Loading…" else "No Shorts to show", Modifier.padding(16.dp))
            if (failed > 0) Text("$failed creator(s) failed to load", Modifier.padding(16.dp))
            if (list != null && !viewing) Row {
                TextButton(onClick = { reload++ }) { Text("Refresh") }
                TextButton(onClick = manage) { Text("Creators") }
            }
        }
        return
    }

    val pager = rememberPagerState(list.indexOfFirst { it.url == start }.coerceAtLeast(0)) { feed?.size ?: 0 }
    LaunchedEffect(pager.settledPage) { paused = false }
    VerticalPager(pager, Modifier.fillMaxSize().background(Color.Black), beyondViewportPageCount = 1, key = { list[it].url }) { page ->
        val entry = list[page]
        val active = page == pager.settledPage
        var attempt by remember { mutableIntStateOf(0) }
        var result by remember { mutableStateOf<Result<StreamInfo>?>(null) }
        var sheet by remember { mutableStateOf<String?>(null) }
        var popover by remember { mutableStateOf("") }
        var vote by remember { mutableStateOf("") }
        var comments by remember { mutableStateOf(-1L) }
        val near = active || page == pager.settledPage + 1
        val info = result?.getOrNull()
        if (near) LaunchedEffect(attempt) { result = stream(entry.url).await() }
        LaunchedEffect(active, info) {
            if (active && info != null) list.getOrNull(page + 1)?.let { stream(it.url) }
        }
        LaunchedEffect(active, paused) {
            if (active && paused && comments < 0) {
                comments = withContext(Dispatchers.IO) { runCatching { Engine.commentCount(entry.url) }.getOrDefault(-1L) }
            }
        }
        val channel = info?.uploaderName ?: entry.channel
        var titleHeight by remember { mutableIntStateOf(0) }
        val titleSpace = with(androidx.compose.ui.platform.LocalDensity.current) { titleHeight.toDp() }

        Box(Modifier.fillMaxSize().clickable { paused = !paused }) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AsyncImage(entry.thumbnail, null, Modifier.fillMaxSize())
                    if (near && info != null) ShortPlayer(info, active, paused || shortsCovered) {
                        if (!viewing) store.watched(entry.creator, entry.url, it, info.duration)
                    }
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(64.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black))))
                }
                Column(Modifier.onSizeChanged { titleHeight = it.height }.padding(start = 12.dp, end = 12.dp, bottom = 32.dp)) {
                    Text(entry.title, Modifier.clickable(enabled = info != null) { paused = true; sheet = "Description" }, maxLines = 2)
                    Row(
                        Modifier.clickable(enabled = info != null) { info?.let { openChannel(it.uploaderUrl, it.uploaderName) } }.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(info?.uploaderAvatars?.lastOrNull()?.url, null, Modifier.size(32.dp).clip(CircleShape).background(Color.DarkGray))
                        Text(channel, Modifier.padding(start = 8.dp))
                    }
                }
            }
            result?.exceptionOrNull()?.let { error ->
                Column(Modifier.align(Alignment.Center).padding(16.dp)) {
                    Text(error.message ?: "Couldn't load")
                    Button(onClick = { cache.remove(entry.url); result = null; attempt++ }) { Text("Retry") }
                }
            }
            if (active && (paused || info == null)) {
                Box(Modifier.safeDrawingPadding()) { IconAction(R.drawable.ui_menu, "", menu) }
            }
            if (active && paused && info != null) Column(
                Modifier.align(Alignment.BottomEnd).padding(bottom = titleSpace + 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                IconAction(R.drawable.ui_like, compact(info.likeCount)) {}
                IconAction(R.drawable.ui_comment, compact(comments)) { sheet = "Comments" }
                IconAction(R.drawable.ui_share, "Share") { share(context, entry.url) }
                Box {
                    IconAction(R.drawable.ui_more, "More") { popover = "main" }
                    DropdownMenu(popover.isNotEmpty(), onDismissRequest = { popover = "" }) {
                        @Composable
                        fun item(label: String, click: () -> Unit) = DropdownMenuItem(text = { Text(label) }, onClick = click)
                        fun pick(action: () -> Unit) { popover = ""; action() }
                        if (popover == "algorithm" || popover == "reset") {
                            item("Creators") { pick(manage) }
                            item("Refresh") { pick { paused = false; reload++ } }
                            item(if (popover == "reset") "Tap again to reset" else "Reset learning") {
                                if (popover == "reset") pick { store.reset() } else popover = "reset"
                            }
                        } else {
                            if (!viewing) item("Algorithm ›") { popover = "algorithm" }
                            item("Description") { pick { sheet = "Description" } }
                            item("Information") { pick { sheet = "Info" } }
                            if (viewingRemoved) item("Restore this Short") {
                                pick { store.setRemoved(entry.url, null); feed = list - entry }
                            } else if (!viewing) {
                                listOf("More like this" to 1.5f, "Less like this" to -1.5f).forEach { (label, delta) ->
                                    item(if (vote == label) "✓ $label" else label) {
                                        pick { if (vote.isEmpty()) { vote = label; store.adjust(entry.creator, delta) } }
                                    }
                                }
                                item("Remove this Short") {
                                    pick { store.setRemoved(entry.url, entry.title); paused = false; feed = list - entry }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (info != null) sheet?.let { InfoSheet(info, it, open, openChannel) { sheet = null } }
    }
}

@Composable
private fun ShortPlayer(info: StreamInfo, active: Boolean, paused: Boolean, onWatched: (Long) -> Unit) {
    val report by rememberUpdatedState(onWatched)
    val context = LocalContext.current
    val options = remember(info) { sources(info, maxSize = 720) }
    var index by remember(info) { mutableIntStateOf(0) }
    var failure by remember(info) { mutableStateOf("") }
    val player = remember(info) {
        ExoPlayer.Builder(context)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 60_000, 500, 1_000).build())
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(1280, 1280).build()
            }
    }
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
        // Progress bar along the bottom of the video, just above the title; drag or tap to seek.
        var progress by remember(info) { mutableFloatStateOf(0f) }
        LaunchedEffect(player, active) {
            while (active) {
                if (player.duration > 0) progress = player.currentPosition.toFloat() / player.duration
                delay(200)
            }
        }
        Slider(
            value = progress.coerceIn(0f, 1f),
            onValueChange = { progress = it; if (player.duration > 0) player.seekTo((it * player.duration).toLong()) },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(20.dp),
            colors = SliderDefaults.colors(thumbColor = Color.Red, activeTrackColor = Color.Red),
        )
        if (failure.isNotEmpty() || options.isEmpty()) Text("Can't play this one $failure", Modifier.align(Alignment.Center))
    }
}
