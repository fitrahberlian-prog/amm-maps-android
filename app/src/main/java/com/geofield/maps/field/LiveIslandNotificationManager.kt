package com.geofield.maps.field

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.geofield.maps.MainActivity
import com.geofield.maps.R
import org.json.JSONObject

/**
 * Live Activity / Dynamic Island notification manager for Android:
 * - Xiaomi HyperOS **Hyper Island** (`miui.focus.param` Focus Notification protocol + `miui.focus.ticker`)
 * - Android 16+ **Live Updates** (`android.requestPromotedOngoing` / promoted ongoing pill)
 * - Standard Android ongoing heads-up live status pill
 *
 * Displays live pill for active Stakeout and red urgent pill for Unsafe Radius alerts,
 * with immediate dismissal when zones are deleted, muted, or exited.
 */
class LiveIslandNotificationManager(context: Context) {
    private val appContext = context.applicationContext
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    companion object {
        private const val CHANNEL_STAKEOUT = "amm_live_island_stakeout"
        private const val CHANNEL_UNSAFE = "amm_live_island_unsafe"
        private const val NOTIF_ID_STAKEOUT = 5201
        private const val NOTIF_ID_UNSAFE = 5202
        const val NOTIF_ID_FOREGROUND = 5300
    }

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = notificationManager ?: return

        val stakeoutChannel = NotificationChannel(
            CHANNEL_STAKEOUT,
            "Live Stakeout (Hyper Island)",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Status jarak & arah Stakeout realtime di Live Island / status bar"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val unsafeChannel = NotificationChannel(
            CHANNEL_UNSAFE,
            "Peringatan Zona Tidak Aman",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Peringatan darurat saat memasuki radius tidak aman"
            enableVibration(false) // Vibration handled directly by panic spam vibrator so mute/delete cancels instantly
            setShowBadge(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        nm.createNotificationChannel(stakeoutChannel)
        nm.createNotificationChannel(unsafeChannel)
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return notificationManager != null
    }

    private fun launchIntent(): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(appContext, 520, intent, flags)
    }

    fun updateStakeoutIsland(
        targetLabel: String,
        distanceLabel: String,
        directionSummary: String,
        arrived: Boolean
    ) {
        if (!canPostNotifications()) return
        val nm = notificationManager ?: return

        val title = if (arrived) "TIBA DI TARGET" else "STAKEOUT • $distanceLabel"
        val body = "$targetLabel • $directionSummary"
        val shortChip = if (arrived) "TIBA" else distanceLabel
        val colorArgb = if (arrived) 0xFF16A34A.toInt() else 0xFFEA580C.toInt()
        val accentHex = if (arrived) "#16A34A" else "#EA580C"

        val extras = buildHyperIslandExtras(
            ticker = shortChip,
            title = title,
            content = body,
            highlightText = shortChip,
            accentHex = accentHex,
            urgent = false
        )

        val largeLogo = runCatching {
            BitmapFactory.decodeResource(appContext.resources, R.drawable.amm_maps_logo)
        }.getOrNull()

        val builder = NotificationCompat.Builder(appContext, CHANNEL_STAKEOUT)
            .setSmallIcon(R.drawable.ic_launcher_amm_fg)
            .setLargeIcon(largeLogo)
            .setContentTitle(title)
            .setContentText(body)
            .setSubText("AMM Maps")
            .setColor(colorArgb)
            .setColorized(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(launchIntent())
            .addExtras(extras)

        nm.notify(NOTIF_ID_STAKEOUT, builder.build())
    }

    fun clearStakeoutIsland() {
        notificationManager?.cancel(NOTIF_ID_STAKEOUT)
    }

    fun showUnsafeRadiusIsland(zoneName: String, isInside: Boolean, distanceMeters: Double) {
        if (!canPostNotifications()) return
        val nm = notificationManager ?: return

        val title = if (isInside) "ZONA TIDAK AMAN!" else "MENDEKATI ZONA BAHAYA"
        val body = if (isInside) {
            "Anda berada di $zoneName — segera menjauh!"
        } else {
            val dStr = if (distanceMeters < 1.0) "${(distanceMeters * 100).toInt()} cm" else "${distanceMeters.toInt()} m"
            "$dStr dari $zoneName"
        }
        val chip = if (isInside) "BAHAYA" else "${distanceMeters.toInt()}m"

        val extras = buildHyperIslandExtras(
            ticker = chip,
            title = title,
            content = body,
            highlightText = chip,
            accentHex = "#DC2626",
            urgent = isInside
        )

        val largeLogo = runCatching {
            BitmapFactory.decodeResource(appContext.resources, R.drawable.amm_maps_logo)
        }.getOrNull()

        val builder = NotificationCompat.Builder(appContext, CHANNEL_UNSAFE)
            .setSmallIcon(R.drawable.ic_launcher_amm_fg)
            .setLargeIcon(largeLogo)
            .setContentTitle(title)
            .setContentText(body)
            .setSubText("AMM Maps")
            .setColor(0xFFDC2626.toInt())
            .setColorized(true)
            .setOngoing(isInside)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(launchIntent())
            .addExtras(extras)

        nm.notify(NOTIF_ID_UNSAFE, builder.build())
    }

    fun clearUnsafeRadiusIsland() {
        notificationManager?.cancel(NOTIF_ID_UNSAFE)
    }

    fun buildForegroundNotification(
        title: String,
        body: String,
        chip: String,
        urgent: Boolean
    ): Notification {
        val channelId = if (urgent) CHANNEL_UNSAFE else CHANNEL_STAKEOUT
        val accentHex = if (urgent) "#DC2626" else "#EA580C"
        val colorArgb = if (urgent) 0xFFDC2626.toInt() else 0xFFEA580C.toInt()
        val extras = buildHyperIslandExtras(
            ticker = chip,
            title = title,
            content = body,
            highlightText = chip,
            accentHex = accentHex,
            urgent = urgent
        )
        val largeLogo = runCatching {
            BitmapFactory.decodeResource(appContext.resources, R.drawable.amm_maps_logo)
        }.getOrNull()

        return NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.drawable.ic_launcher_amm_fg)
            .setLargeIcon(largeLogo)
            .setContentTitle(title)
            .setContentText(body)
            .setSubText("AMM Maps")
            .setColor(colorArgb)
            .setColorized(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(!urgent)
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(if (urgent) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(launchIntent())
            .addExtras(extras)
            .build()
    }

    fun clearAll() {
        clearStakeoutIsland()
        clearUnsafeRadiusIsland()
    }

    /**
     * Builds dual-compatible Live Island extras:
     * 1) Xiaomi HyperOS Hyper Island (`miui.focus.param`, `miui.focus.ticker`, `miui.focus.pic_app`)
     * 2) Android 16+ Promoted Live Updates (`android.requestPromotedOngoing`, `android.shortCriticalText`)
     */
    private fun buildHyperIslandExtras(
        ticker: String,
        title: String,
        content: String,
        highlightText: String,
        accentHex: String,
        urgent: Boolean
    ): Bundle {
        val bundle = Bundle()

        // Android 16+ Live Updates (Promoted Ongoing Chip / Dynamic Island)
        bundle.putBoolean("android.requestPromotedOngoing", true)
        bundle.putString("android.shortCriticalText", ticker.take(7))

        // Xiaomi HyperOS 2 / HyperOS 3 Hyper Island Focus Notification JSON
        val baseInfo = JSONObject().apply {
            put("type", 1)
            put("title", title)
            put("content", content)
            put("colorTitle", "#FFFFFF")
            put("colorContent", "#E2E8F0")
        }
        val highlightInfo = JSONObject().apply {
            put("title", highlightText)
            put("colorTitle", "#FFFFFF")
            put("colorBg", accentHex)
        }
        val islandSmall = JSONObject().apply {
            put("pic", "miui.focus.pic_app")
            put("title", highlightText)
            put("colorTitle", "#FFFFFF")
            put("colorBg", accentHex)
        }
        val paramV2 = JSONObject().apply {
            put("business", "amm_maps_live")
            put("ticker", ticker)
            put("enableFloat", urgent)
            put("updatable", true)
            put("islandFirstFloat", urgent)
            put("baseInfo", baseInfo)
            put("highlightInfo", highlightInfo)
            put("island", islandSmall)
            put("aodTitle", title)
        }
        val root = JSONObject().apply {
            put("param_v2", paramV2)
        }

        bundle.putString("miui.focus.param", root.toString())
        bundle.putString("miui.focus.ticker", ticker)
        bundle.putBoolean("miui.focus.enableFloat", urgent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                bundle.putParcelable(
                    "miui.focus.pic_app",
                    Icon.createWithResource(appContext, R.drawable.amm_maps_logo)
                )
            }
        }
        return bundle
    }
}
