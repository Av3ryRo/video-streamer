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
    var shorts by remember { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet {
                listOf("Home" to false, "Shorts" to true).forEach { (label, target) ->
                    NavigationDrawerItem(
                        label = { Text(label) },
                        selected = shorts == target,
                        onClick = { shorts = target; scope.launch { drawer.close() } },
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TextButton(onClick = { scope.launch { drawer.open() } }) { Text("☰", style = MaterialTheme.typography.titleLarge) }
            if (shorts) ShortsScreen() else App()
        }
        // Declared after the screens so that Back closes an open drawer first.
        BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
    }
    if (shorts) BackHandler(!drawer.isOpen) { shorts = false }
}
