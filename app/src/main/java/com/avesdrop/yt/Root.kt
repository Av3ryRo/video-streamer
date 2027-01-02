package com.avesdrop.yt

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.stream.StreamInfoItem

@Composable
fun Root() {
    var screen by remember { mutableStateOf("Home") }
    var channel by remember { mutableStateOf<Pair<String, String>?>(null) }
    var video by remember { mutableStateOf<String?>(null) }
    var mini by remember { mutableStateOf(false) }
    var playlist by remember { mutableStateOf<PlaylistRef?>(null) }
    var removed by remember { mutableStateOf<String?>(null) }
    var viewer by remember { mutableStateOf<Triple<List<StreamInfoItem>, String, String>?>(null) }
    val openChannel: (String, String) -> Unit = { url, name -> playlist = null; viewer = null; channel = url to name; if (video != null) mini = true }
    val open: (String) -> Unit = { Queue.open(it); video = it; mini = false }
    LaunchedEffect(Queue.requested) {
        Queue.requested?.let { playlist = it; if (video != null) mini = true; viewer = null; Queue.requested = null }
    }
    // Previous, next and autoplay move the queue; the player follows it.
    LaunchedEffect(Queue.moves) { if (Queue.moves > 0) Queue.current?.let { video = it.url } }
    val miniShown = video != null && mini &&
        (viewer == null && (channel != null || playlist != null || screen in listOf("Home", "Playlists", "Channels")))
    LaunchedEffect(channel, playlist, video, mini) {
        shortsCovered = channel != null || playlist != null || (video != null && !mini)
    }
    // The minimized player waits paused on Shorts and Settings.
    LaunchedEffect(mini, miniShown) { if (mini && !miniShown) PlaybackService.player?.pause() }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val menu: () -> Unit = { scope.launch { drawer.open() } }
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet {
                listOf("Home", "Shorts", "Playlists", "Channels", "Settings").forEach { name ->
                    NavigationDrawerItem(
                        label = { Text(name) },
                        selected = screen == name,
                        onClick = { screen = name; channel = null; removed = null; viewer = null; playlist = null; scope.launch { drawer.close() } },
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            if (screen == "Shorts") {
                // Stays composed under other pages, paused, so Back returns to the same spot.
                ShortsScreen(menu, open, openChannel)
            } else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = if (miniShown) 100.dp else 0.dp)) {
                if (screen != "Home") IconAction(R.drawable.ui_menu, "", menu)
                when (screen) {
                    "Playlists" -> PlaylistsScreen()
                    "Settings" -> SettingsScreen { removed = it }
                    "Channels" -> ChannelsScreen { url, name -> channel = url to name }
                    else -> App(menu, open, openChannel)
                }
            }
            if (screen != "Home") BackHandler { screen = "Home" }
            removed?.let { start ->
                BackHandler { removed = null }
                Surface(Modifier.fillMaxSize()) { RemovedShorts(start, menu, open, openChannel) }
            }
            channel?.let { (url, name) ->
                BackHandler { channel = null }
                Surface(Modifier.fillMaxSize()) { Box(Modifier.padding(bottom = if (miniShown) 100.dp else 0.dp)) { ChannelScreen(url, name, menu, open) { items, title, start -> viewer = Triple(items, title, start) } } }
            }
            playlist?.let { ref ->
                BackHandler { playlist = null }
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(bottom = if (miniShown) 100.dp else 0.dp)) { PlaylistScreen(ref, { playlist = null }, open) }
                }
            }
            viewer?.let { (items, title, start) ->
                BackHandler { viewer = null }
                if (video == null || mini) Surface(Modifier.fillMaxSize()) {
                    ChannelShorts(items, title, start, menu, open, openChannel)
                }
            }
            video?.let { url ->
                if (!mini) BackHandler {
                    mini = true
                    if (channel == null && playlist == null && screen !in listOf("Home", "Playlists", "Channels")) { screen = "Home"; removed = null }
                }
                Surface(
                    if (!mini) Modifier.fillMaxSize()
                    else if (miniShown) Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                    else Modifier.size(0.dp),
                    tonalElevation = 3.dp,
                ) {
                    VideoScreen(url, mini, expand = { mini = false }, close = { Queue.close(); video = null; mini = false }, openVideo = open) { link, name ->
                        openChannel(link, name)
                    }
                }
            }
            BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
        }
    }
}
