@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.avesdrop.yt

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem

private val TABS = listOf("VIDEOS" to "videos", "SHORTS" to "shorts", "LIVE" to "livestreams", "PLAYLISTS" to "playlists")

/** Downloads a picture to the cache and hands it to an image app. */
private suspend fun viewImage(context: Context, url: String) {
    runCatching {
        val file = withContext(Dispatchers.IO) {
            val target = File(context.cacheDir, "images").apply { mkdirs() }.resolve("channel.jpg")
            OkHttpClient().newCall(Request.Builder().url(url).build()).execute().use {
                check(it.isSuccessful)
                target.writeBytes(it.body!!.bytes())
            }
            target
        }
        val uri = FileProvider.getUriForFile(context, "com.avesdrop.yt.files", file)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(view, null))
    }.onFailure { Toast.makeText(context, "Couldn't open the image", Toast.LENGTH_SHORT).show() }
}

@Composable
fun ChannelScreen(
    url: String, name: String, menu: () -> Unit, open: (String) -> Unit,
    viewShorts: (List<StreamInfoItem>, String, String) -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Color(0xFF212121)).safeDrawingPadding()) {
        Box {
            Loaded(url, { Engine.channel(url) }) { info -> ChannelPage(url, info, open, viewShorts) }
            IconAction(R.drawable.ui_menu, "", menu)
        }
    }
}

@Composable
private fun ChannelPage(key: String, info: ChannelInfo, open: (String) -> Unit, viewShorts: (List<StreamInfoItem>, String, String) -> Unit) {
    val context = LocalContext.current
    val library = remember { Library(context) }
    val scope = rememberCoroutineScope()
    var added by remember { mutableStateOf(key in library.channels()) }
    var algorithm by remember { mutableStateOf(inAlgorithm(context, key)) }
    var more by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var playlist by remember { mutableStateOf<PlaylistInfoItem?>(null) }
    var handle by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(info.url) { handle = withContext(Dispatchers.IO) { Engine.handle(info.url) } }
    val loaded by produceState<Result<List<InfoItem>>?>(null, tab, playlist) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching<List<InfoItem>> { playlist?.let { Engine.playlist(it.url) } ?: Engine.channelTab(info, TABS[tab].second) }
        }
    }
    val avatar = info.avatars.maxByOrNull { it.width }?.url
    val banner = info.banners.maxByOrNull { it.width }?.url
    val subscribers = if (info.subscriberCount >= 0) compact(info.subscriberCount) else "Hidden"
    val list = loaded?.getOrNull().orEmpty()
    val grid = tab == 1 && playlist == null

    LazyVerticalGrid(
        GridCells.Fixed(3), Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(1.dp), verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Box(Modifier.fillMaxWidth().height(190.dp)) {
                    AsyncImage(
                        banner, "Banner",
                        Modifier.fillMaxWidth().height(110.dp).background(Color.DarkGray)
                            .clickable(enabled = banner != null) { scope.launch { viewImage(context, banner!!) } },
                        contentScale = ContentScale.Crop,
                    )
                    AsyncImage(
                        avatar, "Profile picture",
                        Modifier.padding(start = 16.dp, top = 80.dp).size(96.dp).clip(CircleShape).background(Color.Gray)
                            .clickable(enabled = avatar != null) { scope.launch { viewImage(context, avatar!!) } },
                        contentScale = ContentScale.Crop,
                    )
                    Column(Modifier.padding(start = 124.dp, top = 118.dp, end = 8.dp)) {
                        Text(info.name, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        handle?.let { Text(it, color = Color.LightGray) }
                    }
                }
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(110.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(subscribers)
                        Text("Subscribers")
                    }
                    Button(
                        onClick = { library.toggleChannel(key, info.name); added = !added },
                        shape = RoundedCornerShape(2.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Red, contentColor = Color.White),
                    ) { Text(if (added) "✓ ADDED" else "ADD TO CHANNEL") }
                    Box {
                        TextButton(onClick = { more = true }) { Text("⋮", style = MaterialTheme.typography.titleLarge, color = Color.White) }
                        DropdownMenu(more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(
                                text = { Text(if (algorithm) "Remove from algorithm" else "Add to algorithm") },
                                onClick = { toggleAlgorithm(context, key, info.name); algorithm = !algorithm; more = false },
                            )
                            DropdownMenuItem(text = { Text("Share") }, onClick = { more = false; share(context, info.url) })
                        }
                    }
                }
                Text(
                    info.description.orEmpty(), Modifier.clickable { about = true }.padding(16.dp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.LightGray,
                )
                Row {
                    TABS.forEachIndexed { i, (label, _) ->
                        Text(
                            label,
                            Modifier.weight(1f).background(if (tab == i) Color(0xFF505050) else Color.Transparent)
                                .clickable { tab = i; playlist = null }.padding(vertical = 10.dp),
                            textAlign = TextAlign.Center, maxLines = 1, style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                playlist?.let { TextButton(onClick = { playlist = null }) { Text("‹ ${it.name}") } }
                val current = loaded
                when {
                    current == null -> Text("Loading…", Modifier.padding(16.dp))
                    current.isFailure -> Text("Couldn't load this tab", Modifier.padding(16.dp))
                    list.isEmpty() -> Text("Nothing here yet", Modifier.padding(16.dp))
                }
            }
        }
        items(list, span = { GridItemSpan(if (grid) 1 else maxLineSpan) }) { item ->
            val image = item.thumbnails.lastOrNull()?.url
            when {
                grid -> AsyncImage(
                    image, item.name,
                    Modifier.aspectRatio(9f / 16f).background(Color.Gray).clickable {
                        viewShorts(list.filterIsInstance<StreamInfoItem>(), info.name, item.url)
                    },
                    contentScale = ContentScale.Crop,
                )
                item is StreamInfoItem -> Row_(item.name, item.textualUploadDate.orEmpty(), image) { open(item.url) }
                item is PlaylistInfoItem -> Row_(item.name, "${item.streamCount} videos", image) { playlist = item }
            }
        }
    }
    if (playlist != null) BackHandler { playlist = null }
    if (about) ModalBottomSheet(onDismissRequest = { about = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.7f).padding(horizontal = 16.dp)) {
            item {
                Text("About", style = MaterialTheme.typography.titleLarge)
                Text(
                    linked(org.schabi.newpipe.extractor.stream.Description(info.description.orEmpty(), org.schabi.newpipe.extractor.stream.Description.Type.PLAIN_TEXT)),
                    Modifier.padding(vertical = 12.dp),
                )
                Text("Subscribers: $subscribers")
                Text("Verified: ${if (info.isVerified) "yes" else "no"}")
                handle?.let { Text("Handle: $it") }
                if (info.tags.isNotEmpty()) Text("Tags: ${info.tags.joinToString()}")
                Text(info.url)
            }
        }
    }
}
