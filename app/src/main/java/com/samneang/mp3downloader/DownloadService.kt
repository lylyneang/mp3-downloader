package com.samneang.mp3downloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat

/**
 * Foreground service that runs the yt-dlp download on a background thread,
 * so a download keeps going if the user rotates the phone or switches apps.
 *
 * Why a service instead of a plain coroutine in the Activity: the download
 * can take minutes on slow internet, and an in-Activity download would be
 * killed on rotation / when Android reclaims the Activity. This is the
 * simplest robust option — one service, one worker thread, progress sent
 * back to the Activity through [listener] and through the notification.
 */
class DownloadService : Service() {

    interface DownloadListener {
        fun onProgress(percent: Int, status: String)
        fun onFinished(success: Boolean, message: String)
        fun onYtDlpUpdated(message: String)
    }

    companion object {
        const val ACTION_DOWNLOAD = "com.samneang.mp3downloader.DOWNLOAD"
        const val ACTION_UPDATE_YTDLP = "com.samneang.mp3downloader.UPDATE_YTDLP"
        const val EXTRA_URL = "url"

        private const val NOTIFICATION_ID = 1
        private const val CHANNEL_ID = "mp3_download"

        /** Set by MainActivity in onResume, cleared in onPause. */
        @Volatile
        var listener: DownloadListener? = null

        @Volatile
        var isDownloading = false
            private set

        fun startDownload(context: Context, url: String) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_DOWNLOAD
                putExtra(EXTRA_URL, url)
            }
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }

        fun startYtDlpUpdate(context: Context) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_UPDATE_YTDLP
            }
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = getString(R.string.notif_channel_desc) }
        notificationManager.createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DOWNLOAD -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                if (isDownloading) return START_NOT_STICKY
                isDownloading = true
                startForeground(NOTIFICATION_ID, buildNotification(0, null))
                Thread { runDownload(url) }.start()
            }
            ACTION_UPDATE_YTDLP -> {
                startForeground(NOTIFICATION_ID, buildNotification(0, null))
                Thread { runYtDlpUpdate() }.start()
            }
        }
        return START_NOT_STICKY
    }

    private fun runDownload(url: String) {
        try {
            // First launch: update yt-dlp once (bundled 2025.11.12 is old).
            // Runs in the background, failure here does NOT block the download.
            val prefs = getSharedPreferences("sam_mp3", MODE_PRIVATE)
            if (!prefs.getBoolean("ytdlp_updated_once", false)) {
                try {
                    Mp3Downloader.updateYtDlp(this)
                    prefs.edit().putBoolean("ytdlp_updated_once", true).apply()
                } catch (e: Exception) {
                    // Ignore — download with the bundled binary and show its
                    // own error later if it fails.
                }
            }

            postProgress(0, getString(R.string.preparing))
            val file = Mp3Downloader.downloadMp3(
                this, url,
                onProgress = { percent ->
                    postProgress(percent, getString(R.string.downloading))
                    notificationManager.notify(
                        NOTIFICATION_ID,
                        buildNotification(percent, getString(R.string.downloading))
                    )
                },
                onConverting = {
                    postProgress(100, getString(R.string.converting))
                    notificationManager.notify(
                        NOTIFICATION_ID,
                        buildNotification(100, getString(R.string.converting))
                    )
                }
            )

            if (file == null) {
                postFinished(false, getString(R.string.error_no_title))
            } else {
                val uri = Mp3Downloader.saveMp3ToMusic(this, file, file.nameWithoutExtension)
                file.delete() // cache copy no longer needed
                if (uri != null) {
                    postFinished(true, getString(R.string.done))
                } else {
                    postFinished(false, getString(R.string.error_no_title))
                }
            }
        } catch (e: Exception) {
            // Show the REAL yt-dlp error text — never hide it. This is how
            // the user (and us) can tell e.g. "video unavailable" apart from
            // a site that now needs cookies (Instagram/TikTok/Facebook).
            // For a YouTube 429 / bot-check, put a short Khmer explanation
            // FIRST, then the raw log below it for diagnosis.
            val msg = e.message?.takeIf { it.isNotBlank() } ?: e.toString()
            val shown = if (Mp3Downloader.isBotBlockError(msg)) {
                getString(R.string.error_youtube_blocked) + "\n\n" + msg
            } else {
                msg
            }
            postFinished(false, getString(R.string.status_error_prefix) + shown)
        } finally {
            isDownloading = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun runYtDlpUpdate() {
        try {
            postProgress(0, getString(R.string.updating_ytdlp))
            val status = Mp3Downloader.updateYtDlp(this)
            val prefs = getSharedPreferences("sam_mp3", MODE_PRIVATE)
            prefs.edit().putBoolean("ytdlp_updated_once", true).apply()
            val msg = getString(R.string.ytdlp_updated) + " ($status)"
            mainHandler.post { listener?.onYtDlpUpdated(msg) }
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: e.toString()
            mainHandler.post {
                listener?.onYtDlpUpdated(
                    getString(R.string.ytdlp_update_failed) + ": " + msg
                )
            }
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun postProgress(percent: Int, status: String) {
        mainHandler.post { listener?.onProgress(percent, status) }
    }

    private fun postFinished(success: Boolean, message: String) {
        mainHandler.post { listener?.onFinished(success, message) }
    }

    private fun buildNotification(progress: Int, status: String?): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(status ?: getString(R.string.notif_downloading))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (progress > 0) builder.setProgress(100, progress, false)
        return builder.build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
