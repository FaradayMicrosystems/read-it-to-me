package com.faradaymicrosystems.nobodygenerator.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat

/** Keeps the app alive while audio plays with the screen off. The player itself lives in the view model. */
class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pause = onPause
        if (intent == null || intent.action == ACTION_PAUSE || pause == null) {
            pause?.invoke()
            stopSelf()
            return START_NOT_STICKY
        }
        Notifications.createChannels(this)
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        try {
            ServiceCompat.startForeground(
                this, Notifications.PLAYBACK_ID, Notifications.playing(this, intent.getStringExtra(EXTRA_TITLE).orEmpty()), type,
            )
        } catch (e: Exception) {
            Log.w("NobodyGenerator", "Couldn't keep playback in the foreground", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        const val ACTION_PAUSE = "com.faradaymicrosystems.nobodygenerator.PAUSE"
        private const val EXTRA_TITLE = "title"

        /** Called on the main thread when Pause is tapped in the notification. */
        var onPause: (() -> Unit)? = null

        fun start(context: Context, title: String) {
            // startService, not startForegroundService: this is called with the app on screen, and it
            // can't crash if playback stops again straight away. Refused in the background, which is fine.
            runCatching {
                context.startService(Intent(context, PlaybackService::class.java).putExtra(EXTRA_TITLE, title))
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }
}
