package com.xnotes.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.xnotes.R

/** Foreground service that keeps parallel PDF downloads alive even when the user leaves the app. */
class DownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                finish()
                return START_NOT_STICKY
            }
            else -> {
                val active = intent?.getIntExtra(EXTRA_ACTIVE, 1) ?: 1
                val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Downloading files…"
                ensureChannel()
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
                inFront = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(this, title, active, progress), type) }.isSuccess
                if (!inFront) refuse()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) = refuse()

    override fun onDestroy() {
        inFront = false
        super.onDestroy()
    }

    /** Android's daily allowance for this kind of service has run out. The downloads go on for as long as the app is let run. */
    private fun refuse() {
        refused = true
        finish()
    }

    private fun finish() {
        inFront = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Background Downloads",
                NotificationManager.IMPORTANCE_LOW,
            )
            nm.createNotificationChannel(ch)
        }
    }

    companion object {
        private const val CHANNEL_ID = "notepad_bg_downloads"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_UPDATE = "com.xnotes.action.DOWNLOAD_UPDATE"
        private const val ACTION_STOP = "com.xnotes.action.DOWNLOAD_STOP"
        private const val EXTRA_ACTIVE = "active"
        private const val EXTRA_PROGRESS = "progress"
        private const val EXTRA_TITLE = "title"

        /** Whether the service has its notification up, whether it was asked to, and whether Android refused these downloads one. */
        @Volatile
        private var inFront = false

        @Volatile
        private var wanted = false

        @Volatile
        private var refused = false

        private fun buildNotification(context: Context, title: String, active: Int, progress: Int): Notification {
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_pdf)
                .setContentTitle(title)
                .setContentText(if (active == 1) "1 download in progress" else "$active downloads in progress")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (progress in 0..100) {
                builder.setProgress(100, progress, false)
            } else {
                builder.setProgress(0, 0, true)
            }
            return builder.build()
        }

        fun update(context: Context, active: Int, progress: Int, title: String) {
            val app = context.applicationContext
            wanted = true
            // Once it runs, only the notification changes: starting it again for that costs more, and is refused off screen.
            if (inFront) {
                runCatching { app.getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(app, title, active, progress)) }
                return
            }
            if (refused) return
            val intent = Intent(app, DownloadService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_ACTIVE, active)
                putExtra(EXTRA_PROGRESS, progress)
                putExtra(EXTRA_TITLE, title)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(intent)
                } else {
                    app.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            if (!wanted) return
            wanted = false
            refused = false
            val app = context.applicationContext
            val intent = Intent(app, DownloadService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { app.startService(intent) }
        }
    }
}
