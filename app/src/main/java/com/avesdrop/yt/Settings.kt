package com.avesdrop.yt

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.stream.StreamInfoItem

private val FILES = listOf("shorts", "library", "settings", "history")
private fun Context.prefs(name: String) = getSharedPreferences(name, Context.MODE_PRIVATE)
fun favorPopular(context: Context) = context.prefs("settings").getBoolean("popular", true)

/** YouTube's order, with verified and much-viewed results moved up a few places at most. */
fun boost(results: List<StreamInfoItem>): List<StreamInfoItem> = results.withIndex().sortedBy { (i, item) ->
    val views = (kotlin.math.log10(item.viewCount.coerceAtLeast(1).toDouble()) - 4).coerceIn(0.0, 3.0)
    i - views - if (item.isUploaderVerified) 2.0 else 0.0
}.map { it.value }

private fun export(context: Context, uri: Uri) {
    val root = JSONObject().put("app", "com.avesdrop.yt")
    FILES.forEach { file ->
        val json = JSONObject()
        context.prefs(file).all.forEach { (key, value) ->
            val (type, data) = when (value) {
                is Set<*> -> "set" to JSONArray(value.toList())
                is Float -> "float" to value.toDouble()
                is Long -> "long" to value
                is Boolean -> "boolean" to value
                else -> "string" to value.toString()
            }
            json.put(key, JSONObject().put("type", type).put("data", data))
        }
        root.put(file, json)
    }
    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(root.toString().toByteArray()) }
}

private fun restore(context: Context, uri: Uri) {
    val root = JSONObject(context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
    require(root.optString("app") == "com.avesdrop.yt") { "Not a backup from this app" }
    // Read every section first, so a damaged file changes nothing.
    // Backups from earlier builds have no history; leave the current one alone then.
    val edits = FILES.filter { it != "history" || root.has(it) }.map { file ->
        val json = root.getJSONObject(file)
        val edit = context.prefs(file).edit().clear()
        json.keys().forEach { key ->
            val entry = json.getJSONObject(key)
            when (entry.getString("type")) {
                "set" -> entry.getJSONArray("data").let { a -> edit.putStringSet(key, (0 until a.length()).map(a::getString).toSet()) }
                "float" -> edit.putFloat(key, entry.getDouble("data").toFloat())
                "long" -> edit.putLong(key, entry.getLong("data"))
                "boolean" -> edit.putBoolean(key, entry.getBoolean("data"))
                else -> edit.putString(key, entry.getString("data"))
            }
        }
        edit
    }
    edits.forEach { it.apply() }
}

@Composable
fun SettingsScreen(watchRemoved: (String) -> Unit) {
    val context = LocalContext.current
    var listing by remember { mutableStateOf(false) }
    var hiding by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    if (hiding) {
        androidx.activity.compose.BackHandler { hiding = false }
        val items = version.let { Library(context).hidden().toList() }
        Text(if (items.isEmpty()) "No hidden videos" else "Tap a video to unhide it", Modifier.padding(16.dp))
        androidx.compose.foundation.lazy.LazyColumn {
            items(items.size) { i ->
                ListItem(
                    modifier = Modifier.clickable { Library(context).setHidden(items[i].first, null); version++ },
                    headlineContent = { Text(items[i].second) },
                )
            }
        }
        return
    }
    if (listing) {
        androidx.activity.compose.BackHandler { listing = false }
        val items = removedShorts(context).toList()
        Text(if (items.isEmpty()) "No removed Shorts" else "Removed Shorts", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
        androidx.compose.foundation.lazy.LazyColumn {
            items(items.size) { i ->
                ListItem(
                    modifier = Modifier.clickable { watchRemoved(items[i].first) },
                    headlineContent = { Text(items[i].second) },
                )
            }
        }
        return
    }
    var popular by remember { mutableStateOf(favorPopular(context)) }
    var message by remember { mutableStateOf("") }
    fun attempt(done: String, action: () -> Unit) {
        message = runCatching(action).fold({ done }, { "Failed: ${it.message}" })
        popular = favorPopular(context)
    }
    val save = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) attempt("Backup saved") { export(context, uri) }
    }
    val load = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) attempt("Backup restored") { restore(context, uri) }
    }
    Column(Modifier.padding(16.dp)) {
        Row {
            Text("Favor popular creators in search", Modifier.weight(1f))
            Switch(popular, { popular = it; context.prefs("settings").edit().putBoolean("popular", it).apply() })
        }
        TextButton(onClick = { hiding = true }) { Text("Hidden videos") }
        TextButton(onClick = { listing = true }) { Text("Removed Shorts") }
        Button(onClick = { save.launch("yt-backup-${java.time.LocalDate.now()}.json") }) { Text("Back up") }
        OutlinedButton(onClick = { load.launch(arrayOf("*/*")) }) { Text("Restore") }
        Text("Restoring replaces your current channels, playlists, Shorts creators and learning.")
        OutlinedButton(onClick = { checkNow(context); message = "Checking in the background" }) { Text("Check for new uploads now") }
        var confirm by remember { mutableStateOf(false) }
        OutlinedButton(onClick = {
            if (confirm) attempt("Watch history cleared") { context.prefs("history").edit().clear().apply() }
            confirm = !confirm
        }) { Text(if (confirm) "Tap again to clear" else "Clear watch history") }
        Text(message, Modifier.padding(top = 16.dp))
    }
}
