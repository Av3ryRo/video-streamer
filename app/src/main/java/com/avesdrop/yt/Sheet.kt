@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.avesdrop.yt

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.Page
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo

private val blue = TextLinkStyles(SpanStyle(color = Color(0xFF3EA6FF)))

private fun linked(description: Description): AnnotatedString {
    val raw = description.content()
    if ("${description.type()}" == "HTML") return AnnotatedString.fromHtml(raw, linkStyles = blue)
    return buildAnnotatedString {
        append(raw)
        Regex("https?://\\S+").findAll(raw).forEach {
            addLink(LinkAnnotation.Url(it.value, blue), it.range.first, it.range.last + 1)
        }
    }
}

/** YouTube links open here (timestamps seek); everything else goes to the browser. */
@Composable
private fun InAppLinks(info: StreamInfo, open: (String) -> Unit, dismiss: () -> Unit, content: @Composable () -> Unit) {
    val browser = LocalUriHandler.current
    val handler = object : UriHandler {
        override fun openUri(uri: String) {
            val id = Regex("(?:youtu\\.be/|youtube\\.com/(?:watch\\?v=|shorts/|live/))([\\w-]{11})").find(uri)?.groupValues?.get(1)
            val seconds = Regex("[?&]t=(\\d+)").find(uri)?.groupValues?.get(1)?.toLong()
            if (id == info.id && seconds != null) PlaybackService.player?.takeIf { info.duration > 0 }?.seekTo(seconds * 1000)
            else if (id != null) open("https://www.youtube.com/watch?v=$id")
            else { runCatching { browser.openUri(uri) } }
            dismiss()
        }
    }
    CompositionLocalProvider(LocalUriHandler provides handler, content = content)
}

@Composable
fun InfoSheet(info: StreamInfo, kind: String, open: (String) -> Unit, openChannel: (String, String) -> Unit, dismiss: () -> Unit) {
    // One fixed height: a swipe down from the top of the list closes it.
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        InAppLinks(info, open, dismiss) {
            var comments by remember { mutableStateOf<Result<List<CommentsInfoItem>>?>(null) }
            if (kind == "Comments") LaunchedEffect(info.url) {
                comments = withContext(Dispatchers.IO) { runCatching { Engine.comments(info.url) } }
            }
            LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.7f).padding(horizontal = 16.dp)) {
                item { Text(kind, style = MaterialTheme.typography.titleLarge) }
                when (kind) {
                    "Description" -> item { Text(linked(info.description)) }
                    "Info" -> item {
                        fun count(n: Long) = if (n >= 0) "%,d".format(n) else "hidden"
                        Text(
                            "${info.name}\n\nChannel: ${info.uploaderName}\nSubscribers: ${count(info.uploaderSubscriberCount)}\n" +
                                "Views: ${count(info.viewCount)}\nLikes: ${count(info.likeCount)}\n" +
                                "Uploaded: ${info.textualUploadDate ?: "unknown"}\nCategory: ${info.category}"
                        )
                    }
                    else -> {
                        if (comments == null) item { Text("Loading…") }
                        if (comments?.isFailure == true) item { Text("Comments couldn't load") }
                        items(comments?.getOrNull().orEmpty()) { c ->
                            val visit = { url: String, name: String -> dismiss(); openChannel(url, name) }
                            Comment(c, visit)
                            Replies(info.url, c, visit)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Comment(c: CommentsInfoItem, visit: (String, String) -> Unit, indent: Boolean = false) {
    val context = LocalContext.current
    fun profile() {
        if (c.uploaderUrl.isNullOrBlank()) Toast.makeText(context, "No channel for this commenter", Toast.LENGTH_SHORT).show()
        else visit(c.uploaderUrl, c.uploaderName)
    }
    Column(Modifier.fillMaxWidth().padding(start = if (indent) 32.dp else 0.dp, top = 12.dp)) {
        Row(Modifier.clickable { profile() }, verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(c.uploaderAvatars.firstOrNull()?.url, null, Modifier.size(24.dp).clip(CircleShape))
            Text(c.uploaderName, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium)
        }
        Text(linked(c.commentText), Modifier.padding(top = 4.dp))
        if (c.likeCount >= 0) Text("${c.likeCount} likes", style = MaterialTheme.typography.bodySmall)
    }
}

/** Replies appear four at a time; the engine's pages are buffered in between. */
@Composable
private fun Replies(url: String, parent: CommentsInfoItem, visit: (String, String) -> Unit) {
    val first = parent.replies ?: return
    var loaded by remember(parent.commentId) { mutableStateOf(emptyList<CommentsInfoItem>()) }
    var next by remember(parent.commentId) { mutableStateOf<Page?>(first) }
    var shown by remember(parent.commentId) { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun more() {
        busy = true
        failed = false
        scope.launch {
            val target = shown + 4
            runCatching {
                while (loaded.size < target) {
                    val page = next ?: break
                    val (items, following) = withContext(Dispatchers.IO) { Engine.replies(url, page) }
                    loaded = loaded + items
                    next = following
                }
            }.onFailure { failed = true }
            shown = minOf(target, loaded.size)
            busy = false
        }
    }
    loaded.take(shown).forEach { Comment(it, visit, indent = true) }
    val label = when {
        busy -> "Loading…"
        failed -> "Couldn't load, try again"
        shown == 0 -> if (parent.replyCount > 0) "${parent.replyCount} replies" else "Replies"
        shown < loaded.size || next != null -> "More"
        else -> null
    }
    if (label != null) TextButton(onClick = { more() }, enabled = !busy, modifier = Modifier.padding(start = 24.dp)) { Text(label) }
}
