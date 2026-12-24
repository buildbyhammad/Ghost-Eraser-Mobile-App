package com.example.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Google Play compliant dataSync ForegroundService that keeps Android network/DNS active
 * while uploading, polling, or downloading a Colab T4 video job even when the screen turns off.
 */
class ColabProcessingService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isRunning = false
                releaseWakeLock()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val stage = intent.getStringExtra(EXTRA_STAGE).orEmpty().ifBlank { "Processing on Colab T4..." }
                val progress = intent.getIntExtra(EXTRA_PROGRESS, 0).coerceIn(0, 100)
                val notif = buildNotification(this, stage, progress)
                val nm = getSystemService(NotificationManager::class.java)
                nm?.notify(NOTIFICATION_ID, notif)
                return START_NOT_STICKY
            }
            else -> {
                val stage = intent?.getStringExtra(EXTRA_STAGE).orEmpty().ifBlank { "Connecting to Colab T4..." }
                val progress = intent?.getIntExtra(EXTRA_PROGRESS, 0)?.coerceIn(0, 100) ?: 0
                isRunning = true
                acquireWakeLock()
                val notif = buildNotification(this, stage, progress)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notif)
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        releaseWakeLock()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(PowerManager::class.java) ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GhostEraser:ColabSyncWakeLock").apply {
                setReferenceCounted(false)
                acquire(15 * 60 * 1000L) // 15 min hard safety cap
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
            wakeLock = null
        }
    }

    private fun ensureChannel() {
        ensureChannelForContext(this)
    }

    companion object {
        private const val CHANNEL_ID = "ghosteraser_colab_sync"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_START = "com.example.action.COLAB_START"
        private const val ACTION_UPDATE = "com.example.action.COLAB_UPDATE"
        private const val ACTION_STOP = "com.example.action.COLAB_STOP"
        private const val EXTRA_STAGE = "stage"
        private const val EXTRA_PROGRESS = "progress"

        @Volatile
        private var isRunning: Boolean = false

        private fun ensureChannelForContext(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        "Colab Video Processing",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Keeps Colab T4 upload and cleaning active when screen turns off"
                        setShowBadge(false)
                    }
                    nm.createNotificationChannel(channel)
                }
            }
        }

        private fun buildNotification(context: Context, stage: String, progress: Int): Notification {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(stage)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setProgress(100, progress, progress <= 0)
                .setContentIntent(pi)
                .build()
        }

        fun start(context: Context, stage: String) {
            runCatching {
                ensureChannelForContext(context)
                val intent = Intent(context, ColabProcessingService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_STAGE, stage)
                    putExtra(EXTRA_PROGRESS, 5)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun update(context: Context, stage: String, progressFraction: Float) {
            if (!isRunning) return
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                val pct = (progressFraction * 100f).toInt().coerceIn(0, 100)
                nm.notify(NOTIFICATION_ID, buildNotification(context, stage, pct))
            }
        }

        fun stop(context: Context) {
            isRunning = false
            runCatching {
                context.stopService(Intent(context, ColabProcessingService::class.java))
            }
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm?.cancel(NOTIFICATION_ID)
            }
        }
    }
}
