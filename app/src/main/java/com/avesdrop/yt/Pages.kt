package com.avesdrop.yt

import android.content.Context
import android.text.Html
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Channels and playlists, on this phone only. */
private class Library(context: Context) {
    private val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private fun load(key: String) = JSONObject(prefs.getString(key, "{}")!!)
    private fun save(key: String, value: JSONObject) = prefs.edit().putString(key, value.toString()).apply()
    fun channels(): Map<String, String> = load("channels").let { j -> j.keys().asSequence().associateWith { j.getString(it) } }
    fun toggleChannel(url: String, name: String) =
        save("channels", load("channels").apply { if (has(url)) remove(url) else put(url, name) })
    fun playlists(): List<String> = load("playlists").keys().asSequence().toList()
    fun videos(list: String): Map<String, String> =
        load("playlists").optJSONObject(list)?.let { j -> j.keys().asSequence().associateWith { j.getString(it) } }.orEmpty()
    fun put(list: String, url: String, title: String) = save("playlists", load("playlists").apply {
        put(list, (optJSONObject(list) ?: JSONObject()).put(url, title))
    })
    fun remove(list: String, url: String) = save("playlists", load("playlists").apply { optJSONObject(list)?.remove(url) })
    fun delete(list: String) = save("playlists", load("playlists").apply { remove(list) })
}

/** Runs a blocking engine call; shows the error with a Retry button if it fails. */
@Composable
private fun <T> Loaded(key: Any, block: () -> T, content: @Composable (T) -> Unit) {
    var attempt by remember(key) { mutableIntStateOf(0) }
    var result by remember(key) { mutableStateOf<Result<T>?>(null) }
    LaunchedEffect(key, attempt) { result = withContext(Dispatchers.IO) { runCatching(block) } }
    val current = result
    when {
        current == null -> Text("Loading…", Modifier.padding(16.dp))
        current.isSuccess -> content(current.getOrThrow())
        else -> Column(Modifier.padding(16.dp)) {
            Text(current.exceptionOrNull()?.message ?: "Failed")
            Button(onClick = { result = null; attempt++ }) { Text("Retry") }
        }
    }
}

@Composable
private fun Row_(title: String, sub: String, image: String?, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(bottom = 16.dp)) {
        if (image != null) AsyncImage(image, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        Text(title, Modifier.padding(horizontal = 16.dp), maxLines = 2)
        Text(sub, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun VideoScreen(url: String, mini: Boolean, expand: () -> Unit, close: () -> Unit, openVideo: (String) -> Unit, openChannel: (String, String) -> Unit) {
    var sheet by remember(url) { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val library = Library(context)
    var version by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var expanded by remember(url) { mutableStateOf(false) }
    Column(if (mini) Modifier.fillMaxWidth() else Modifier.fillMaxSize().safeDrawingPadding()) {
        if (mini) TextButton(onClick = close, Modifier.align(androidx.compose.ui.Alignment.End).height(28.dp)) { Text("✕ Close") }
        Loaded(url, { Engine.video(url) }) { info ->
            VideoPlayer(info, mini, expand)
            val added = version.let { info.uploaderUrl in library.channels() }
            sheet?.let { InfoSheet(info, it, openVideo) { sheet = null } }
            if (!mini) LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Column(Modifier.padding(16.dp)) {
                        Text(info.name, Modifier.clickable { sheet = "Description" }, style = MaterialTheme.typography.titleMedium)
                        Text("%,d views".format(info.viewCount))
                        TextButton(onClick = { openChannel(info.uploaderUrl, info.uploaderName) }) { Text(info.uploaderName) }
                        Row {
                            Button(onClick = { library.toggleChannel(info.uploaderUrl, info.uploaderName); version++ }) {
                                Text(if (added) "✓ In Channels" else "Add to Channels")
                            }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = { saving = true }) { Text("Save") }
                        }
                        Row {
                            if (info.likeCount >= 0) IconAction(R.drawable.ui_like, "%,d".format(info.likeCount)) {}
                            IconAction(R.drawable.ui_comment, "Comments") { sheet = "Comments" }
                            IconAction(R.drawable.ui_share, "Share") { share(context, url) }
                            Box {
                                var more by remember { mutableStateOf(false) }
                                IconAction(R.drawable.ui_more, "More") { more = true }
                                DropdownMenu(more, onDismissRequest = { more = false }) {
                                    listOf("Description" to "Description", "Information" to "Info").forEach { (label, kind) ->
                                        DropdownMenuItem(text = { Text(label) }, onClick = { more = false; sheet = kind })
                                    }
                                }
                            }
                        }
                        Text("Related", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                    }
                }
                items(info.relatedItems.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>()) {
                    Row_(it.name, it.uploaderName.orEmpty(), it.thumbnails.lastOrNull()?.url) { openVideo(it.url) }
                }
            }
            if (saving) {
                var name by remember { mutableStateOf("") }
                fun add(list: String) { library.put(list, url, info.name); saving = false }
                AlertDialog(
                    onDismissRequest = { saving = false },
                    title = { Text("Save to playlist") },
                    text = {
                        Column {
                            library.playlists().forEach { TextButton(onClick = { add(it) }) { Text(it) } }
                            OutlinedTextField(name, { name = it }, placeholder = { Text("New playlist") }, singleLine = true)
                        }
                    },
                    confirmButton = { TextButton(onClick = { if (name.isNotBlank()) add(name.trim()) }) { Text("Create") } },
                )
            }
        }
    }
}

@Composable
fun ChannelsScreen(open: (String, String) -> Unit) {
    val channels = Library(LocalContext.current).channels()
    if (channels.isEmpty()) Text("Add channels from a video page.", Modifier.padding(16.dp))
    LazyColumn { items(channels.toList()) { (url, name) -> Row_(name, "", null) { open(url, name) } } }
}

@Composable
fun ChannelScreen(url: String, name: String, open: (String) -> Unit) {
    val library = Library(LocalContext.current)
    var added by remember(url) { mutableStateOf(url in library.channels()) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Text(name, Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = { library.toggleChannel(url, name); added = !added }) {
            Text(if (added) "✓ In Channels (tap to remove)" else "Add to Channels")
        }
        Loaded(url, { Engine.uploads(url) }) { videos ->
            LazyColumn { items(videos) { Row_(it.name, it.textualUploadDate.orEmpty(), it.thumbnails.lastOrNull()?.url) { open(it.url) } } }
        }
    }
}

@Composable
fun PlaylistsScreen(open: (String) -> Unit) {
    val library = Library(LocalContext.current)
    var list by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }
    val current = list
    val names = version.let { library.playlists() }
    val videos = version.let { current?.let(library::videos).orEmpty() }
    if (current == null) {
        if (names.isEmpty()) Text("Save a video to create a playlist.", Modifier.padding(16.dp))
        LazyColumn { items(names) { Row_(it, "${library.videos(it).size} videos", null) { list = it } } }
    } else {
        androidx.activity.compose.BackHandler { list = null }
        var confirm by remember { mutableStateOf(false) }
        Text(current, Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = { if (confirm) { library.delete(current); list = null; version++ } else confirm = true }) {
            Text(if (confirm) "Tap again to delete" else "Delete playlist")
        }
        LazyColumn {
            items(videos.toList()) { (url, title) ->
                ListItem(
                    modifier = Modifier.clickable { open(url) },
                    headlineContent = { Text(title) },
                    trailingContent = { TextButton(onClick = { library.remove(current, url); version++ }) { Text("Remove") } },
                )
            }
        }
    }
}
