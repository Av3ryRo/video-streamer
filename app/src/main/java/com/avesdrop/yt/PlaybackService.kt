package com.avesdrop.yt

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/** Keeps the video player alive in the background and provides the media controls. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val current = player ?: return stopSelf()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, current).setSessionActivity(open).build().also { addSession(it) }
        running = this
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    private fun close() {
        session?.let { removeSession(it); it.release() }
        session = null
    }

    override fun onDestroy() {
        close()
        if (running === this) running = null
        super.onDestroy()
    }

    companion object {
        var player: Player? = null
        private var running: PlaybackService? = null

        /** Call before releasing the player. */
        fun end() {
            running?.close()
            player = null
        }
    }
}
