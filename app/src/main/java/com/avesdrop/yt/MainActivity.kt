package com.avesdrop.yt

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.*
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        scheduleChecks(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Root() }
            }
        }
    }
}

@Composable
fun App(open: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    var results by remember { mutableStateOf(emptyList<StreamInfoItem>()) }
    var status by remember { mutableStateOf("") }
    var retry by remember { mutableStateOf<(() -> Unit)?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val context = androidx.compose.ui.platform.LocalContext.current

    fun <T> load(block: () -> T, done: (T) -> Unit) {
        job?.cancel()
        status = "Loading…"
        retry = null
        job = scope.launch {
            try {
                val value = withContext(Dispatchers.IO) { block() }
                status = ""
                done(value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignInConfirmNotBotException) {
                status = "YouTube challenged this connection. Change network, then tap Retry."
                retry = { load(block, done) }
            } catch (e: Exception) {
                retry = { load(block, done) }
                status = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }

    fun search(text: String) {
        if (text.isBlank()) return
        query = text
        results = emptyList()
        focus.clearFocus()
        load({ Engine.search(text) }) {
            results = if (favorPopular(context)) boost(it) else it
            if (it.isEmpty()) status = "No results"
        }
    }

    LaunchedEffect(query, focused) {
        if (!focused || query.isBlank()) { suggestions = emptyList(); return@LaunchedEffect }
        delay(250)
        suggestions = withContext(Dispatchers.IO) { runCatching { Engine.suggest(query) }.getOrDefault(emptyList()) }
    }

    val atHome = !focused && results.isEmpty() && status.isEmpty()
    BackHandler(!atHome) {
        job?.cancel()
        status = ""
        focus.clearFocus(); results = emptyList(); query = ""
    }

    Column(Modifier.fillMaxSize()) {
        // A weighted spacer keeps the same text field alive while it moves to the top.
        if (atHome) Spacer(Modifier.weight(0.6f))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(16.dp).onFocusChanged { focused = it.isFocused },
            placeholder = { Text("Search") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search(query) }),
        )
        if (status.isNotEmpty()) Text(status, Modifier.align(Alignment.CenterHorizontally).padding(16.dp))
        if (status.isNotEmpty()) retry?.let { again ->
            Button(
                onClick = { load({ Engine.reset() }) { again() } },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text("Retry") }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (focused) {
                items(suggestions) {
                    Text(it, Modifier.fillMaxWidth().clickable { search(it) }.padding(16.dp))
                }
            } else {
                items(results) { item ->
                    Column(Modifier.clickable { open(item.url) }.padding(bottom = 16.dp)) {
                        AsyncImage(item.thumbnails.lastOrNull()?.url, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                        Text(item.name, Modifier.padding(horizontal = 16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(item.uploaderName.orEmpty(), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
