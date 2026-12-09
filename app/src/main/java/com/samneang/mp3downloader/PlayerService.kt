package com.samneang.mp3downloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service that keeps music playing when the phone is locked or
 * the user leaves the app, and shows the media notification with
 * Previous / Play-Pause / Next / Stop buttons (the same controls as the
 * in-app mini-player bar).
 *
 * The service only runs while a song is loaded in [PlayerManager]. Closing
 * the mini-player (✕) stops playback and stops this service.
 */
class PlayerService : Service(), PlayerManager.Listener {

    companion object {
        const val ACTION_TOGGLE = "com.samneang.mp3downloader.PLAYER_TOGGLE"
        const val ACTION_NEXT = "com.samneang.mp3downloader.PLAYER_NEXT"
        const val ACTION_PREV = "com.samneang.mp3downloader.PLAYER_PREV"
        const val ACTION_STOP = "com.samneang.mp3downloader.PLAYER_STOP"

        private const val NOTIFICATION_ID = 2
        private const val CHANNEL_ID = "mp3_playing"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, PlayerService::class.java)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PlayerService::class.java))
        }
    }

    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.player_notif_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = getString(R.string.player_notif_desc) }
            notificationManager.createNotificationChannel(channel)
        }
        PlayerManager.addListener(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> PlayerManager.togglePlayPause()
            ACTION_NEXT -> PlayerManager.next(manual = true)
            ACTION_PREV -> PlayerManager.prev()
            ACTION_STOP -> PlayerManager.stop()
        }
        // (Re)show the notification for the current state. If nothing is
        // loaded any more, stop instead of showing an empty notification.
        if (PlayerManager.currentTrack == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }
        return START_STICKY
    }

    override fun onStateChanged() {
        if (PlayerManager.currentTrack == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            notificationManager.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlayerService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(): Notification {
        val track = PlayerManager.currentTrack
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, PlayerActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(track?.title ?: getString(R.string.app_name))
            .setContentText(
                getString(R.string.now_playing) + " • " + getString(R.string.app_name)
            )
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.prev), serviceIntent(ACTION_PREV, 1))
            .addAction(
                0,
                getString(if (PlayerManager.isPlaying) R.string.pause else R.string.play),
                serviceIntent(ACTION_TOGGLE, 2)
            )
            .addAction(0, getString(R.string.next), serviceIntent(ACTION_NEXT, 3))
            .addAction(0, getString(R.string.stop), serviceIntent(ACTION_STOP, 4))
            .build()
    }

    override fun onDestroy() {
        PlayerManager.removeListener(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
