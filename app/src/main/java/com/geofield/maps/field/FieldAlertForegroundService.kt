package com.geofield.maps.field

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * Foreground Service keeping GPS tracking, Stakeout guidance, Unsafe Radius spam vibration,
 * TTS voice alerts, and Xiaomi Hyper Island / Android Live Updates alive in background & lock screen.
 */
class FieldAlertForegroundService : Service() {

    private lateinit var liveIslandManager: LiveIslandNotificationManager

    companion object {
        const val ACTION_UPDATE = "com.geofield.maps.action.UPDATE_LIVE_SERVICE"
        const val ACTION_STOP = "com.geofield.maps.action.STOP_LIVE_SERVICE"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_BODY = "extra_body"
        const val EXTRA_CHIP = "extra_chip"
        const val EXTRA_URGENT = "extra_urgent"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun startOrUpdate(
            context: Context,
            title: String,
            body: String,
            chip: String,
            urgent: Boolean
        ) {
            val intent = Intent(context.applicationContext, FieldAlertForegroundService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_BODY, body)
                putExtra(EXTRA_CHIP, chip)
                putExtra(EXTRA_URGENT, urgent)
            }
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }
        }

        fun stop(context: Context) {
            if (!isRunning) return
            val intent = Intent(context.applicationContext, FieldAlertForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.applicationContext.stopService(intent)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        liveIslandManager = LiveIslandNotificationManager(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            isRunning = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "AMM Maps Aktif"
        val body = intent?.getStringExtra(EXTRA_BODY) ?: "Pemantauan Stakeout & Zona Tidak Aman berjalan"
        val chip = intent?.getStringExtra(EXTRA_CHIP) ?: "AKTIF"
        val urgent = intent?.getBooleanExtra(EXTRA_URGENT, false) ?: false

        val notification = liveIslandManager.buildForegroundNotification(
            title = title,
            body = body,
            chip = chip,
            urgent = urgent
        )
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    LiveIslandNotificationManager.NOTIF_ID_FOREGROUND,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(LiveIslandNotificationManager.NOTIF_ID_FOREGROUND, notification)
            }
            isRunning = true
        }.onFailure {
            // Fallback without typed foreground service if location permission revoked
            runCatching {
                startForeground(LiveIslandNotificationManager.NOTIF_ID_FOREGROUND, notification)
                isRunning = true
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
