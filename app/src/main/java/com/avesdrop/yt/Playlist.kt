package com.avesdrop.yt

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import org.schabi.newpipe.extractor.playlist.PlaylistInfo

private class Track(val url: String, val title: String, val sub: String, val image: String?)
private class Data(val by: String, val description: String, val tracks: List<Track>)

private fun length(seconds: Long) = if (seconds > 0) " • %d:%02d".format(seconds / 60, seconds % 60) else ""

@Composable
fun PlaylistScreen(ref: PlaylistRef, back: () -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val library = remember { Library(context) }
    var version by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        if (ref.local) {
            val data = version.let {
                Data("you", "", library.videos(ref.url).map { (url, value) ->
                    // Saved as title, channel, seconds; older saves hold only the title.
                    val part = value.split('\t')
                    val id = Regex("(?:v=|shorts/|youtu\\.be/)([\\w-]{11})").find(url)?.groupValues?.get(1)
                    Track(url, part[0], part.getOrElse(1) { "" } + length(part.getOrNull(2)?.toLongOrNull() ?: 0),
                        id?.let { v -> "https://i.ytimg.com/vi/$v/mqdefault.jpg" })
                })
            }
            Body(ref, data, back, open, remove = { library.remove(ref.url, it); version++ }) { library.delete(ref.url); back() }
        } else {
            Loaded(ref.url, {
                val info = PlaylistInfo.getInfo(org.schabi.newpipe.extractor.ServiceList.YouTube, ref.url)
                Data(info.uploaderName.orEmpty(), info.description?.content().orEmpty(), info.relatedItems.map {
                    Track(it.url, it.name, it.uploaderName.orEmpty() + length(it.duration), it.thumbnails.lastOrNull()?.url)
                })
            }) { Body(ref, it, back, open, null, null) }
        }
    }
}

@Composable
private fun Body(ref: PlaylistRef, data: Data, back: () -> Unit, open: (String) -> Unit, remove: ((String) -> Unit)?, delete: (() -> Unit)?) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var informing by remember { mutableStateOf<String?>(null) }
    val link = if (ref.local) data.tracks.joinToString("\n") { it.url } else ref.url
    fun play(list: List<Track>, start: Track) {
        Queue.playlist(ref, list.map { Queued(it.url, it.title) }, start.url)
        open(start.url)
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconAction(R.drawable.ui_back, "", back)
                Spacer(Modifier.weight(1f))
                IconAction(R.drawable.ui_share, "") { share(context, link) }
                if (delete != null) Box {
                    IconAction(R.drawable.ui_more, "") { menu = true }
                    DropdownMenu(menu, onDismissRequest = { menu = false; confirm = false }) {
                        DropdownMenuItem(
                            text = { Text(if (confirm) "Tap again to delete" else "Delete playlist") },
                            onClick = { if (confirm) delete() else confirm = true },
                        )
                    }
                }
            }
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(data.tracks.firstOrNull()?.image, null, Modifier.size(150.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(ref.name, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text("by ${data.by}", color = Color.Gray)
                    Text("Playlist • ${data.tracks.size} videos", color = Color.Gray)
                }
            }
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(
                    onClick = { data.tracks.shuffled().let { if (it.isNotEmpty()) play(it, it.first()) } },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(4.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                ) { Text("⇄ SHUFFLE") }
                OutlinedButton(
                    onClick = { data.tracks.firstOrNull()?.let { play(data.tracks, it) } },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(4.dp),
                ) { Text("▶ PLAY", color = Color.White) }
            }
            if (data.description.isNotBlank()) Text(data.description, Modifier.padding(horizontal = 16.dp), color = Color.Gray)
        }
        items(data.tracks) { track ->
            var more by remember { mutableStateOf(false) }
            Row(Modifier.clickable { play(data.tracks, track) }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(track.image, null, Modifier.size(64.dp), contentScale = ContentScale.Crop)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.sub, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                }
                Box {
                    IconAction(R.drawable.ui_more, "") { more = true }
                    DropdownMenu(more, onDismissRequest = { more = false }) {
                        if (remove != null) DropdownMenuItem(text = { Text("Remove") }, onClick = { more = false; remove(track.url) })
                        DropdownMenuItem(text = { Text("Share") }, onClick = { more = false; share(context, track.url) })
                        DropdownMenuItem(text = { Text("View information") }, onClick = { more = false; informing = track.url })
                    }
                }
            }
        }
    }
    informing?.let { url ->
        Loaded(url, { Engine.video(url) }) { info -> InfoSheet(info, "Info", open, { _, _ -> }) { informing = null } }
    }
}
