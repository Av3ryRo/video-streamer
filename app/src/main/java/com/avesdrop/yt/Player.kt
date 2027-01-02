@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.avesdrop.yt

import android.app.Activity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import android.app.PictureInPictureParams
import android.content.Intent
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import android.text.Html
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.SubtitlesStream
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Playable sources, best first. */
fun sources(info: StreamInfo, maxSize: Int = 1080): List<Pair<String, MediaSource>> {
    val http = DefaultHttpDataSource.Factory().setUserAgent(USER_AGENT)
    val progressive = ProgressiveMediaSource.Factory(DataSource.Factory { ChunkedDataSource(http.createDataSource()) })
    val title = MediaMetadata.Builder().setTitle(info.name).setArtist(info.uploaderName).build()
    fun src(url: String) = progressive.createMediaSource(MediaItem.Builder().setUri(url).setMediaMetadata(title).build())
    fun Stream.direct() = isUrl && deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
    val list = mutableListOf<Pair<String, MediaSource>>()

    val video = info.videoOnlyStreams
        .filter { it.direct() && it.format == MediaFormat.MPEG_4 && minOf(it.width, it.height) <= maxSize && it.codec.orEmpty().startsWith("avc1") }
        .maxByOrNull { it.height }
    val audio = info.audioStreams
        .filter { it.direct() && it.format == MediaFormat.M4A }
        // Original voice first; auto-dubbed and descriptive tracks only if nothing else exists.
        .maxWithOrNull(
            compareBy(
                { when (it.audioTrackType) { AudioTrackType.ORIGINAL -> 2; null -> 1; else -> 0 } },
                { it.averageBitrate },
            )
        )
    if (video != null && audio != null) {
        list += "${minOf(video.width, video.height)}p" to MergingMediaSource(src(video.content), src(audio.content))
    }
    info.videoStreams.filter { it.direct() }.maxByOrNull { it.height }
        ?.let { list += "${minOf(it.width, it.height)}p fallback" to src(it.content) }
    if (info.hlsUrl.isNotEmpty()) {
        val hls = "HLS" to HlsMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(info.hlsUrl))
        // Live streams play best over HLS.
        if (info.streamType.name.contains("LIVE_STREAM") && !info.streamType.name.startsWith("POST")) list.add(0, hls) else list += hls
    }
    return list
}

@Composable
fun VideoPlayer(info: StreamInfo, mini: Boolean, expand: () -> Unit) {
    val context = LocalContext.current
    var cap by remember(info) { mutableIntStateOf(720) }
    val history = remember { context.getSharedPreferences("history", 0) }
    val resumeAt = remember(info) { if (info.duration > 0) history.getLong(info.id, 0L) else 0L }
    var pill by remember(info) { mutableStateOf(resumeAt > 5_000) }
    var position by remember(info) { mutableLongStateOf(0L) }
    var track by remember(info) { mutableStateOf<SubtitlesStream?>(null) }
    var cues by remember(info) { mutableStateOf(emptyList<Cue>()) }
    var menu by remember { mutableStateOf(false) }
    fun save(at: Long) {
        if (info.duration <= 0) return
        if (at > info.duration * 1000 - 10_000) history.edit().remove(info.id).apply()
        else if (at > 15_000) history.edit().putLong(info.id, at).apply()
    }
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    LaunchedEffect(track) {
        cues = emptyList()
        val wanted = track ?: return@LaunchedEffect
        cues = withContext(Dispatchers.IO) { runCatching { subtitles(wanted.content) }.getOrDefault(emptyList()) }
        if (cues.isEmpty()) track = null
    }
    var fullscreen by remember(info) { mutableStateOf(false) }
    var fresh by remember(info) { mutableStateOf(info) }
    var refused by remember(info) { mutableIntStateOf(0) }
    val options = remember(fresh, cap) { sources(fresh, cap) }
    val latest by rememberUpdatedState(options)
    val qualities = remember(info) {
        info.videoOnlyStreams.filter { it.codec.orEmpty().startsWith("avc1") }
            .map { minOf(it.width, it.height) }.filter { it in 144..1080 }.distinct().sortedDescending()
    }
    val activity = context as Activity
    if (fullscreen) {
        BackHandler { fullscreen = false }
        DisposableEffect(Unit) {
            val bars = android.view.WindowInsets.Type.systemBars()
            val video = info.videoOnlyStreams.firstOrNull()
            // Upright videos stay in portrait.
            if (video == null || video.width >= video.height) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            activity.window.insetsController?.hide(bars)
            onDispose {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                activity.window.insetsController?.show(bars)
            }
        }
    }
    var index by remember(info) { mutableIntStateOf(0) }
    var error by remember(info) { mutableStateOf("") }
    val player = remember(info) {
        ExoPlayer.Builder(context)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }
    var pip by remember { mutableStateOf(false) }
    DisposableEffect(info, mini) {
        val host = activity as ComponentActivity
        val upright = info.videoOnlyStreams.firstOrNull()?.let { it.height > it.width } == true
        fun params(auto: Boolean) = PictureInPictureParams.Builder()
            .setAspectRatio(if (upright) Rational(9, 16) else Rational(16, 9))
            .setAutoEnterEnabled(auto).build()
        val listener = Consumer<PictureInPictureModeChangedInfo> {
            pip = it.isInPictureInPictureMode
            // Closing the small window stops playback instead of leaving it running unseen.
            if (!pip && host.lifecycle.currentState == Lifecycle.State.CREATED) PlaybackService.player?.pause()
        }
        host.addOnPictureInPictureModeChangedListener(listener)
        host.setPictureInPictureParams(params(!mini))
        onDispose {
            host.removeOnPictureInPictureModeChangedListener(listener)
            host.setPictureInPictureParams(params(false))
        }
    }

    // A 403 gets fresh links, twice at most, before the backup source is used.
    LaunchedEffect(refused) {
        if (refused == 0) return@LaunchedEffect
        delay(2000)
        val again = withContext(Dispatchers.IO) { runCatching { Engine.video(info.url) }.getOrNull() }
        if (again != null) fresh = again else if (index < latest.lastIndex) index++
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                error += "${latest[index].first}: ${e.errorCodeName} ${e.cause?.message.orEmpty()}\n"
                val status = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                if (status == 403 && refused < 2) refused++ else if (index < latest.lastIndex) index++
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && Queue.autoplay(context)) Queue.step(1)
            }
        }
        player.addListener(listener)
        PlaybackService.player = player
        context.startService(Intent(context, PlaybackService::class.java))
        onDispose {
            save(player.currentPosition)
            PlaybackService.end()
            context.stopService(Intent(context, PlaybackService::class.java))
            player.release()
        }
    }
    LaunchedEffect(player, options, index) {
        options.getOrNull(index)?.let {
            val position = player.currentPosition
            player.setMediaSource(it.second)
            if (position > 0) player.seekTo(position)
            player.prepare()
            player.play()
        }
    }

    LaunchedEffect(player) {
        var played = 0
        while (true) {
            delay(250)
            position = player.currentPosition
            if (player.isPlaying) {
                played++
                if (played >= 32) pill = false // the pill stays for about 8 seconds
                if (played % 20 == 0) save(position)
            }
        }
    }

    Row(Modifier.clickable(enabled = mini, onClick = expand), verticalAlignment = Alignment.CenterVertically) {
    Box(if (mini) Modifier.size(128.dp, 72.dp) else if (fullscreen || pip) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
    AndroidView(
        factory = {
            PlayerView(it).apply {
                keepScreenOn = true
                setFullscreenButtonClickListener { full -> fullscreen = full }
            }
        },
        update = { it.player = player; it.useController = false; it.setFullscreenButtonState(fullscreen) },
        modifier = Modifier.fillMaxSize(),
    )
        if (!pip && !mini) Controls(player, { back?.onBackPressed() }, { fullscreen = !fullscreen }) {
            Box {
                var open by remember { mutableStateOf(false) }
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ui_cc), "Subtitles", tint = if (track != null) Color.Red else Color.White) }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Off") }, onClick = { track = null; menu = false })
                    info.subtitles.forEach { option ->
                        val auto = if (option.isAutoGenerated) " (auto)" else ""
                        DropdownMenuItem(text = { Text(option.displayLanguageName + auto) }, onClick = { track = option; menu = false })
                    }
                }
                IconButton(onClick = { open = true }, Modifier.padding(start = 48.dp)) { Icon(painterResource(R.drawable.ui_gear), "Settings") }
                DropdownMenu(open, onDismissRequest = { open = false }) {
                    qualities.forEach { size ->
                        DropdownMenuItem(text = { Text((if (size == cap) "✓ " else "") + "${size}p") }, onClick = { index = 0; cap = size; open = false })
                    }
                    HorizontalDivider()
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                        DropdownMenuItem(
                            text = { Text((if (player.playbackParameters.speed == speed) "✓ " else "") + "${speed}x") },
                            onClick = { player.setPlaybackSpeed(speed); open = false },
                        )
                    }
                }
            }
        }
        if (pill && !pip && !mini) {
            val s = resumeAt / 1000
            val time = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
            Text(
                "Skip to $time",
                Modifier.align(Alignment.TopCenter).padding(top = 12.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))
                    .clickable { player.seekTo(resumeAt); pill = false }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                color = Color.White,
            )
        }
        cues.takeUnless { mini }?.lastOrNull { position >= it.start && position < it.end }?.let {
            Text(
                it.text,
                Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp, start = 16.dp, end = 16.dp)
                    .background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 6.dp),
                color = Color.White,
            )
        }
        // Lets a tap on the small picture reach the row.
        if (mini) Box(Modifier.fillMaxSize().clickable(onClick = expand))
    }
        if (mini) {
            Text(info.name, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            var playing by remember { mutableStateOf(player.playWhenReady) }
            LaunchedEffect(player) { while (true) { playing = player.playWhenReady; delay(250) } }
            TextButton(onClick = { player.playWhenReady = !player.playWhenReady }) { Text(if (playing) "Pause" else "Play") }
        }
    }
    if (mini) return
    Text(
        "Playing ${options.getOrNull(index)?.first ?: "nothing"}" + if (refused > 0) " · links refreshed $refused×" else "",
        Modifier.padding(horizontal = 12.dp), style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
    )
    if (error.isNotEmpty()) Text(error, Modifier.padding(16.dp))
}

private class Cue(val start: Long, val end: Long, val text: String)

private fun millis(time: String) =
    (time.split(':').fold(0.0) { total, part -> total * 60 + part.toDouble() } * 1000).toLong()

/** Downloads a track as WebVTT and reads its cues. */
private fun subtitles(url: String): List<Cue> {
    val vtt = Engine.text(url.replace(Regex("fmt=[^&]*"), "fmt=vtt"))
    return vtt.replace("\r", "").split("\n\n").mapNotNull { block ->
        val lines = block.lines()
        val at = lines.indexOfFirst { "-->" in it }
        if (at < 0) return@mapNotNull null
        val start = millis(lines[at].substringBefore("-->").trim())
        val end = millis(lines[at].substringAfter("-->").trim().substringBefore(' '))
        val raw = lines.drop(at + 1).joinToString("\n").replace(Regex("<[^>]*>"), "")
        val text = raw.lines().joinToString("\n") { Html.fromHtml(it, Html.FROM_HTML_MODE_COMPACT).toString().trim() }.trim()
        if (text.isEmpty()) null else Cue(start, end, text)
    }
}
