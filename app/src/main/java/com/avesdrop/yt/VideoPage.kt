@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.avesdrop.yt

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

@Composable
fun VideoScreen(url: String, mini: Boolean, expand: () -> Unit, close: () -> Unit, openVideo: (String) -> Unit, openChannel: (String, String) -> Unit) {
    Column(if (mini) Modifier.fillMaxWidth() else Modifier.fillMaxSize().safeDrawingPadding()) {
        if (mini) TextButton(onClick = close, Modifier.align(Alignment.End).height(28.dp)) { Text("✕ Close") }
        Loaded(url, { Engine.video(url) }) { info ->
            val related = remember(info) { info.relatedItems.filterIsInstance<StreamInfoItem>() }
            LaunchedEffect(info) { Queue.loaded(url, info.name, related.map { it.url to it.name }) }
            VideoPlayer(info, mini, expand)
            if (!mini) Details(url, info, related, openVideo, openChannel)
        }
    }
}

@Composable
private fun Details(url: String, info: StreamInfo, related: List<StreamInfoItem>, openVideo: (String) -> Unit, openChannel: (String, String) -> Unit) {
    val context = LocalContext.current
    val library = remember { Library(context) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var queue by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var exact by remember { mutableStateOf(false) }
    var added by remember { mutableStateOf(info.uploaderUrl in library.channels()) }
    var hidden by remember { mutableStateOf(library.hidden().keys) }
    var informing by remember { mutableStateOf<String?>(null) }
    var handle by remember { mutableStateOf<String?>(null) }
    var count by remember { mutableStateOf(-1L) }
    var first by remember { mutableStateOf("") }
    LaunchedEffect(url) {
        withContext(Dispatchers.IO) {
            handle = Engine.handle(info.uploaderUrl)
            runCatching { Engine.commentCount(url) }.onSuccess { count = it }
            runCatching { Engine.comments(url).firstOrNull()?.commentText?.content() }.onSuccess { first = it.orEmpty() }
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(12.dp)) {
                Text(info.name, Modifier.clickable { sheet = "Description" }, style = MaterialTheme.typography.titleLarge)
                Text("${compact(info.viewCount)} views  ${info.textualUploadDate.orEmpty()}", color = Color.Gray)
                Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable { openChannel(info.uploaderUrl, info.uploaderName) }, verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(info.uploaderAvatars.lastOrNull()?.url, null, Modifier.size(40.dp).clip(CircleShape))
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(info.uploaderName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            handle?.let { Text(it, color = Color.Gray, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    if (info.uploaderSubscriberCount >= 0) Text(compact(info.uploaderSubscriberCount), Modifier.padding(horizontal = 8.dp), color = Color.Gray)
                    Button(
                        onClick = { library.toggleChannel(info.uploaderUrl, info.uploaderName); added = !added },
                        shape = RoundedCornerShape(2.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Red, contentColor = Color.White),
                    ) { Text(if (added) "✓ ADDED" else "ADD TO CHANNEL") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val likes = if (exact && info.likeCount >= 0) "%,d".format(info.likeCount) else compact(info.likeCount)
                    IconAction(R.drawable.ui_like, likes) { exact = !exact }
                    IconAction(R.drawable.ui_queue, "Queue") { queue = true }
                    IconAction(R.drawable.ui_share, "Share") { share(context, url) }
                    IconAction(R.drawable.ui_info, "Info") { sheet = "Info" }
                    IconAction(R.drawable.ui_save, "Save") { saving = true }
                }
                Surface(Modifier.fillMaxWidth().clickable { sheet = "Comments" }, RoundedCornerShape(12.dp), tonalElevation = 6.dp) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Comments " + if (count >= 0) compact(count) else "")
                        if (first.isNotEmpty()) Text(
                            android.text.Html.fromHtml(first, 0).toString(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        items(related.filter { it.url !in hidden }) { item ->
            var more by remember { mutableStateOf(false) }
            Column(Modifier.clickable { openVideo(item.url) }.padding(bottom = 12.dp)) {
                AsyncImage(item.thumbnails.lastOrNull()?.url, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Row(Modifier.padding(start = 12.dp, top = 8.dp)) {
                    AsyncImage(item.uploaderAvatars.lastOrNull()?.url, null, Modifier.size(36.dp).clip(CircleShape))
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${item.uploaderName.orEmpty()} · ${compact(item.viewCount)} views", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                    }
                    Box {
                        Text("⋮", Modifier.clickable { more = true }.padding(horizontal = 14.dp), style = MaterialTheme.typography.titleLarge)
                        DropdownMenu(more, onDismissRequest = { more = false }) {
                            fun pick(action: () -> Unit) { more = false; action() }
                            DropdownMenuItem(text = { Text("Add to queue") }, onClick = { pick { Queue.add(item.url, item.name) } })
                            DropdownMenuItem(text = { Text("Share") }, onClick = { pick { share(context, item.url) } })
                            DropdownMenuItem(text = { Text("Hide this content") }, onClick = {
                                pick { library.setHidden(item.url, item.name); hidden = library.hidden().keys }
                            })
                            DropdownMenuItem(text = { Text("View information") }, onClick = { pick { informing = item.url } })
                        }
                    }
                }
            }
        }
    }
    sheet?.let { InfoSheet(info, it, openVideo, openChannel) { sheet = null } }
    informing?.let { other -> Loaded(other, { Engine.video(other) }) { InfoSheet(it, "Info", openVideo, openChannel) { informing = null } } }
    if (queue) ModalBottomSheet(onDismissRequest = { queue = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val state = rememberLazyListState()
        LaunchedEffect(Queue.index) { state.animateScrollToItem((Queue.index - 1).coerceAtLeast(0)) }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.7f), state) {
            itemsIndexed(Queue.items) { i, entry ->
                Text(
                    entry.title.ifEmpty { "Video" },
                    Modifier.fillMaxWidth()
                        .background(if (i == Queue.index) Color(0xFF505050) else Color.Transparent)
                        .clickable {
                            queue = false
                            val videos = entry.list
                            if (videos == null) Queue.jump(i)
                            else videos.firstOrNull()?.let {
                                Queue.playlist(entry.title.removePrefix("Playlist: "), videos, it.url)
                                openVideo(it.url)
                            }
                        }
                        .padding(16.dp),
                    maxLines = 2,
                )
            }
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
