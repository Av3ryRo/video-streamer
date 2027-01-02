package com.avesdrop.yt

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import java.time.Instant
import kotlinx.coroutines.*
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem

private val TYPES = listOf("All", "Videos", "Channels", "Playlists", "Live")
private val LENGTHS = listOf("Any", "Under 4 min", "4–20 min", "Over 20 min")
private val AGES = listOf("Any time", "Today", "This week", "This month", "This year")
private val AGE_DAYS = listOf(0L, 1L, 7L, 31L, 366L)

private fun matches(item: InfoItem, type: Int, length: Int, age: Int, hidden: Set<String>): Boolean {
    if (item !is StreamInfoItem) return type != 4 && length == 0 && age == 0
    if (item.url in hidden) return false
    if (type == 4 && !item.streamType.name.contains("LIVE_STREAM")) return false
    val lengthOk = when (length) {
        1 -> item.duration in 1L..239L
        2 -> item.duration in 240L..1200L
        3 -> item.duration > 1200
        else -> true
    }
    // Results without a date can't pass a date filter.
    val date = item.uploadDate?.instant
    val ageOk = age == 0 || (date != null && date.isAfter(Instant.now().minusSeconds(AGE_DAYS[age] * 86_400)))
    return lengthOk && ageOk
}

@Composable
fun App(menu: () -> Unit, open: (String) -> Unit, openChannel: (String, String) -> Unit) {
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var focused by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    var results by remember { mutableStateOf(emptyList<InfoItem>()) }
    var next by remember { mutableStateOf<Page?>(null) }
    var status by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var type by remember { mutableIntStateOf(0) }
    var length by remember { mutableIntStateOf(0) }
    var age by remember { mutableIntStateOf(0) }
    var filtering by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val list = rememberLazyListState()
    val hidden = Library(context).hidden().keys

    fun load(page: Page?) {
        job?.cancel()
        status = "Loading…"
        val contentType = listOf("all", "videos", "channels", "playlists", "all")[type]
        job = scope.launch {
            try {
                var (items, following) = withContext(Dispatchers.IO) { Engine.search(query, contentType, page) }
                if (favorPopular(context)) {
                    val videos = boost(items.filterIsInstance<StreamInfoItem>()).iterator()
                    items = items.map { if (it is StreamInfoItem) videos.next() else it }
                }
                results = (results + items).distinctBy { it.url }
                next = following
                status = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }

    fun restart() {
        results = emptyList()
        next = null
        load(null)
    }

    fun search(text: String) {
        if (text.isBlank()) return
        field = TextFieldValue(text, TextRange(text.length))
        query = text
        focus.clearFocus()
        restart()
    }

    LaunchedEffect(field.text, focused) {
        if (!focused || field.text.isBlank()) { suggestions = emptyList(); return@LaunchedEffect }
        delay(250)
        suggestions = withContext(Dispatchers.IO) { runCatching { Engine.suggest(field.text) }.getOrDefault(emptyList()) }
    }

    val shown = results.filter { matches(it, type, length, age, hidden) }
    val nearEnd by remember { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 4 } }
    // Loads more while scrolling. Strict filters stop after about 200 results to spare requests.
    LaunchedEffect(nearEnd, status, next, focused) {
        if (nearEnd && !focused && status.isEmpty() && next != null && results.size < 200 + shown.size * 5) load(next)
    }

    val atHome = !focused && query.isEmpty()
    fun leave() {
        job?.cancel()
        focus.clearFocus()
        field = TextFieldValue("")
        query = ""
        results = emptyList()
        status = ""
    }
    BackHandler(!atHome) { leave() }

    Column(Modifier.fillMaxSize()) {
        if (atHome) {
            IconAction(R.drawable.ui_menu, "", menu)
            Spacer(Modifier.weight(0.6f))
        }
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Back arrow while typing, sidebar button on the results.
            if (focused) IconAction(R.drawable.ui_back, "") { leave() }
            else if (!atHome) IconAction(R.drawable.ui_menu, "", menu)
            TextField(
                value = field,
                onValueChange = { field = it },
                modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
                placeholder = { Text("Search") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search(field.text) }),
            )
            if (!atHome) IconAction(R.drawable.ui_filter, "") { filtering = true }
        }
        if (atHome) Spacer(Modifier.weight(1f))
        else if (focused) LazyColumn(Modifier.weight(1f)) {
            items(suggestions) {
                Row(Modifier.fillMaxWidth().clickable { search(it) }, verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f).padding(16.dp))
                    IconAction(R.drawable.ui_fill, "") { field = TextFieldValue(it, TextRange(it.length)) }
                }
            }
        } else LazyColumn(Modifier.weight(1f), list) {
            items(shown) { item ->
                val image = item.thumbnails.lastOrNull()?.url
                when (item) {
                    is StreamInfoItem -> Row_(item.name, "${item.uploaderName.orEmpty()} · ${compact(item.viewCount)} views", image) { open(item.url) }
                    is ChannelInfoItem -> Row_(item.name, "Channel · ${compact(item.subscriberCount)} subscribers", image) { openChannel(item.url, item.name) }
                    is PlaylistInfoItem -> Row_(item.name, "Playlist · ${item.streamCount} videos", image) {
                        Queue.requested = PlaylistRef(item.url, item.name, false)
                    }
                }
            }
            item {
                if (status.isNotEmpty()) Column(Modifier.padding(16.dp)) {
                    Text(status)
                    if (status != "Loading…") Button(onClick = { Engine.reset(); load(next) }) { Text("Retry") }
                } else if (shown.isEmpty()) Text("No results", Modifier.padding(16.dp))
            }
        }
    }

    if (filtering) AlertDialog(
        onDismissRequest = { filtering = false },
        title = { Text("Filters") },
        text = {
            Column {
                @Composable
                fun choice(label: String, options: List<String>, selected: Int, pick: (Int) -> Unit) {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { expanded = true }) { Text("$label: ${options[selected]} ▾") }
                        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                            options.forEachIndexed { i, option -> DropdownMenuItem(text = { Text(option) }, onClick = { expanded = false; pick(i) }) }
                        }
                    }
                }
                choice("Type", TYPES, type) { type = it; if (query.isNotEmpty()) restart() }
                choice("Length", LENGTHS, length) { length = it }
                choice("Uploaded", AGES, age) { age = it }
            }
        },
        confirmButton = { TextButton(onClick = { filtering = false }) { Text("Done") } },
    )
}
