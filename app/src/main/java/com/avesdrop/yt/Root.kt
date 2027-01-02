package com.avesdrop.yt

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun Root() {
    var screen by remember { mutableStateOf("Home") }
    var channel by remember { mutableStateOf<Pair<String, String>?>(null) }
    var video by remember { mutableStateOf<String?>(null) }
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
                if (channel == null && video == null) ShortsScreen(menu)
            } else Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                TextButton(onClick = menu) { Text("☰", style = MaterialTheme.typography.titleLarge) }
                when (screen) {
                    "Playlists" -> PlaylistsScreen { video = it }
                    "Settings" -> SettingsScreen()
                    "Channels" -> ChannelsScreen { url, name -> channel = url to name }
                    else -> App { video = it }
                }
            }
            if (screen != "Home") BackHandler { screen = "Home" }
            channel?.let { (url, name) ->
                BackHandler { channel = null }
                Surface(Modifier.fillMaxSize()) { ChannelScreen(url, name) { video = it } }
            }
            video?.let { url ->
                BackHandler { video = null }
                Surface(Modifier.fillMaxSize()) {
                    VideoScreen(url, openVideo = { video = it }) { link, name -> channel = link to name; video = null }
                }
            }
            BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
        }
    }
}
