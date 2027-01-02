package com.avesdrop.yt

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import kotlinx.coroutines.delay

private fun clock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Player buttons and the double-tap seek zones (outer 35% on each side). */
@Composable
fun BoxScope.Controls(player: Player, minimize: () -> Unit, fullscreen: () -> Unit, extras: @Composable () -> Unit) {
    val context = LocalContext.current
    var visible by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(true) }
    var taps by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var label by remember { mutableStateOf("") }
    var resume by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<Int, Long>?>(null) }

    LaunchedEffect(player) {
        while (true) { position = player.currentPosition; playing = player.playWhenReady; delay(200) }
    }
    // After the last seek tap: resume quickly, and end the tap streak after a second.
    LaunchedEffect(taps) {
        if (taps == 0) return@LaunchedEffect
        delay(150)
        if (resume) player.play()
        resume = false
        delay(850)
        label = ""; total = 0
    }
    // A lone tap shows or hides the buttons once it can no longer become a double tap.
    LaunchedEffect(pending) {
        if (pending != null) { delay(300); visible = !visible; pending = null }
    }

    fun seek(side: Int) {
        if (player.playWhenReady) { resume = true; player.pause() }
        player.seekTo((player.currentPosition + side * 5000).coerceAtLeast(0))
        total += side * 5
        val sign = if (total > 0 || (total == 0 && side > 0)) "+" else "-"
        label = "$sign${kotlin.math.abs(total)}"
        taps++
    }

    Box(Modifier.matchParentSize().pointerInput(player) {
        detectTapGestures { at ->
            val side = if (at.x < size.width * 0.35f) -1 else if (at.x > size.width * 0.65f) 1 else 0
            val now = System.currentTimeMillis()
            val first = pending
            if (side != 0 && label.isNotEmpty()) seek(side)
            else if (side != 0 && first?.first == side && now - first.second < 300) { pending = null; seek(side) }
            else pending = side to now
        }
    })
    if (label.isNotEmpty()) Text(
        label,
        Modifier.align(if (label.startsWith("+")) Alignment.CenterEnd else Alignment.CenterStart)
            .padding(32.dp).background(Color.Black.copy(alpha = 0.6f)).padding(12.dp),
        color = Color.White,
    )
    if (!visible) return

    @Composable
    fun button(icon: Int, name: String, modifier: Modifier = Modifier, click: () -> Unit) =
        IconButton(onClick = click, modifier) { Icon(painterResource(icon), name, tint = Color.White) }

    button(R.drawable.ui_down, "Minimize", Modifier.align(Alignment.TopStart), minimize)
    Row(Modifier.align(Alignment.TopEnd), verticalAlignment = Alignment.CenterVertically) {
        Switch(Queue.autoplay(context), { Queue.setAutoplay(context, it) })
        extras()
    }
    Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
        button(R.drawable.ui_prev, "Previous") { Queue.step(-1) }
        button(if (playing) R.drawable.ui_pause else R.drawable.ui_play, "Play or pause") {
            if (player.playWhenReady) player.pause() else player.play()
            playing = player.playWhenReady
        }
        button(R.drawable.ui_next, "Next") { Queue.step(1) }
    }
    Column(Modifier.align(Alignment.BottomCenter)) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${clock(position)} / ${clock(player.duration)}", Modifier.weight(1f), color = Color.White)
            button(R.drawable.ui_full, "Fullscreen", click = fullscreen)
        }
        Slider(
            value = if (player.duration > 0) position.toFloat() / player.duration else 0f,
            onValueChange = { position = (it * player.duration.coerceAtLeast(0)).toLong(); player.seekTo(position) },
            modifier = Modifier.height(24.dp),
            colors = SliderDefaults.colors(thumbColor = Color.Red, activeTrackColor = Color.Red),
        )
    }
}
