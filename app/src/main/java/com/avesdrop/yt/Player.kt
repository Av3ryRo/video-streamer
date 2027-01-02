@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.avesdrop.yt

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
    fun src(url: String) = progressive.createMediaSource(MediaItem.fromUri(url))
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
fun VideoPlayer(info: StreamInfo) {
    val context = LocalContext.current
    val options = remember(info) { sources(info) }
    var index by remember(info) { mutableIntStateOf(0) }
    var error by remember(info) { mutableStateOf("") }
    val player = remember(info) { ExoPlayer.Builder(context).build() }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                error += "${options[index].first}: ${e.errorCodeName} ${e.cause?.message.orEmpty()}\n"
                if (index < options.lastIndex) index++
            }
        }
        player.addListener(listener)
        onDispose { player.release() }
    }
    LaunchedEffect(player, index) {
        options.getOrNull(index)?.let {
            val position = player.currentPosition
            player.setMediaSource(it.second)
            if (position > 0) player.seekTo(position)
            player.prepare()
            player.play()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }

    AndroidView(
        factory = { PlayerView(it).apply { keepScreenOn = true } },
        update = { it.player = player },
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
    )
    Text("Source: ${options.getOrNull(index)?.first ?: "none found"}", Modifier.padding(horizontal = 16.dp))
    if (error.isNotEmpty()) Text(error, Modifier.padding(16.dp))
}
