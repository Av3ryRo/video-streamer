package com.avesdrop.yt

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun Root() {
    var screen by remember { mutableStateOf("Home") }
    var channel by remember { mutableStateOf<Pair<String, String>?>(null) }
    var video by remember { mutableStateOf<String?>(null) }
    var mini by remember { mutableStateOf(false) }
    val open: (String) -> Unit = { video = it; mini = false }
    val miniShown = video != null && mini && screen == "Home" && channel == null
    // The minimized player lives on Home only, and waits paused while you are elsewhere.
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
                        onClick = { screen = name; scope.launch { drawer.close() } },
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            if (screen == "Shorts") {
                // Not composed under another page, so nothing keeps playing behind it.
                if (channel == null && (video == null || mini)) ShortsScreen(menu, open)
            } else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = if (miniShown) 100.dp else 0.dp)) {
                TextButton(onClick = menu) { Text("☰", style = MaterialTheme.typography.titleLarge) }
                when (screen) {
                    "Playlists" -> PlaylistsScreen(open)
                    "Settings" -> SettingsScreen()
                    "Channels" -> ChannelsScreen { url, name -> channel = url to name }
                    else -> App(open)
                }
            }
            if (screen != "Home") BackHandler { screen = "Home" }
            channel?.let { (url, name) ->
                BackHandler { channel = null }
                Surface(Modifier.fillMaxSize()) { ChannelScreen(url, name, open) }
            }
            video?.let { url ->
                if (!mini) BackHandler { mini = true; screen = "Home"; channel = null }
                Surface(
                    if (!mini) Modifier.fillMaxSize()
                    else if (miniShown) Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                    else Modifier.size(0.dp),
                    tonalElevation = 3.dp,
                ) {
                    VideoScreen(url, mini, expand = { mini = false }, close = { video = null; mini = false }, openVideo = open) { link, name ->
                        channel = link to name; video = null
                    }
                }
            }
            BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
        }
    }
}
