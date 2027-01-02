@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.avesdrop.yt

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
fun InfoSheet(info: StreamInfo, kind: String, open: (String) -> Unit, dismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss) {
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
                            ListItem(
                                overlineContent = { Text(c.uploaderName) },
                                headlineContent = { Text(linked(c.commentText)) },
                                supportingContent = { if (c.likeCount >= 0) Text("${c.likeCount} likes") },
                            )
                        }
                    }
                }
            }
        }
    }
}
