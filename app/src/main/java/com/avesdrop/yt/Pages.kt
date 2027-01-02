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
class Library(context: Context) {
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
    fun hidden(): Map<String, String> = load("hidden").let { j -> j.keys().asSequence().associateWith { j.getString(it) } }
    fun setHidden(url: String, title: String?) =
        save("hidden", load("hidden").apply { if (title == null) remove(url) else put(url, title) })
    fun delete(list: String) = save("playlists", load("playlists").apply { remove(list) })
}

/** Runs a blocking engine call; shows the error with a Retry button if it fails. */
@Composable
fun <T> Loaded(key: Any, block: () -> T, content: @Composable (T) -> Unit) {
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
fun Row_(title: String, sub: String, image: String?, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(bottom = 16.dp)) {
        if (image != null) AsyncImage(image, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        Text(title, Modifier.padding(horizontal = 16.dp), maxLines = 2)
        Text(sub, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun ChannelsScreen(open: (String, String) -> Unit) {
    val channels = Library(LocalContext.current).channels()
    if (channels.isEmpty()) Text("Add channels from a video page.", Modifier.padding(16.dp))
    LazyColumn { items(channels.toList()) { (url, name) -> Row_(name, "", null) { open(url, name) } } }
}

@Composable
fun PlaylistsScreen() {
    val library = Library(LocalContext.current)
    val names = library.playlists()
    if (names.isEmpty()) Text("Save a video to create a playlist.", Modifier.padding(16.dp))
    LazyColumn { items(names) { Row_(it, "${library.videos(it).size} videos", null) { Queue.requested = PlaylistRef(it, it, true) } } }
}
