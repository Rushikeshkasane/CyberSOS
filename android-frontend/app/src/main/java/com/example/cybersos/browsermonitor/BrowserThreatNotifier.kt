package com.example.cybersos.browsermonitor

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.cybersos.R
import java.util.concurrent.ConcurrentHashMap

/**
 * Handles notifications for the Browser Threat Monitor without touching the existing Gmail/WhatsApp
 * or QR notification pipelines.
 *
 * - Persistent low-importance foreground service notification while VPN monitoring is active.
 * - High-risk domain alert notifications with per-domain deduplication and lock-screen privacy.
 */
object BrowserThreatNotifier {
    private const val TAG = "BrowserThreatNotifier"
    private val lastAlertTimestampByDomain = ConcurrentHashMap<String, Long>()

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val serviceChannel = NotificationChannel(
            BrowserMonitorConfig.NOTIFICATION_CHANNEL_SERVICE,
            context.getString(R.string.browser_monitor_channel_service_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.browser_monitor_channel_service_desc)
            setShowBadge(false)
        }

        val alertChannel = NotificationChannel(
            BrowserMonitorConfig.NOTIFICATION_CHANNEL_ALERTS,
            context.getString(R.string.browser_monitor_channel_alerts_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.browser_monitor_channel_alerts_desc)
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }

        manager.createNotificationChannel(serviceChannel)
        manager.createNotificationChannel(alertChannel)
    }

    fun buildForegroundNotification(context: Context, upstreamDns: String): Notification {
        ensureChannels(context)

        val openIntent = Intent(context, BrowserThreatMonitorActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            BrowserMonitorConfig.SERVICE_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, BrowserThreatVpnService::class.java).apply {
            action = BrowserMonitorConfig.ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            context,
            BrowserMonitorConfig.SERVICE_NOTIFICATION_ID + 1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, BrowserMonitorConfig.NOTIFICATION_CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_shield_check)
            .setContentTitle(context.getString(R.string.browser_monitor_notif_active_title))
            .setContentText(
                context.getString(R.string.browser_monitor_notif_active_text, upstreamDns)
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openPendingIntent)
            .addAction(
                R.drawable.ic_close,
                context.getString(R.string.browser_monitor_action_stop),
                stopPendingIntent
            )
            .build()
    }

    /**
     * Posts a lock-screen-private alert only for [DomainRiskLevel.HIGH_RISK] domains,
     * deduplicated per domain within [BrowserMonitorConfig.ALERT_DEDUP_WINDOW_MS].
     */
    fun notifyHighRiskDomain(
        context: Context,
        entity: BrowserDomainThreatEntity,
        result: DomainAnalysisResult,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (result.riskLevel != DomainRiskLevel.HIGH_RISK) return false
        if (!shouldSendAlert(result.domain, nowMillis)) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false

        return try {
            ensureChannels(context)
            val detailIntent = Intent(context, BrowserThreatResultActivity::class.java).apply {
                putExtra(BrowserMonitorConfig.EXTRA_THREAT_ID, entity.id)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                entity.id.hashCode(),
                detailIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val publicVersion = NotificationCompat.Builder(context, BrowserMonitorConfig.NOTIFICATION_CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_shield_warning)
                .setContentTitle(context.getString(R.string.browser_monitor_alert_public_title))
                .setContentText(context.getString(R.string.browser_monitor_alert_public_text))
                .build()

            val notification = NotificationCompat.Builder(context, BrowserMonitorConfig.NOTIFICATION_CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_shield_warning)
                .setContentTitle(context.getString(R.string.browser_monitor_alert_title))
                .setContentText(
                    context.getString(R.string.browser_monitor_alert_text, result.domain)
                )
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(
                        "${result.domain}\n${result.reasons.firstOrNull().orEmpty()}\n\n${result.recommendedAction}"
                    )
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(context).notify(entity.domain.hashCode(), notification)
            true
        } catch (error: SecurityException) {
            Log.w(TAG, "Notification permission revoked while posting domain threat alert", error)
            false
        }
    }

    internal fun shouldSendAlert(domain: String, nowMillis: Long): Boolean {
        val lastSent = lastAlertTimestampByDomain[domain]
        if (lastSent != null && nowMillis - lastSent < BrowserMonitorConfig.ALERT_DEDUP_WINDOW_MS) {
            return false
        }
        lastAlertTimestampByDomain[domain] = nowMillis
        return true
    }

    internal fun clearDedupCache() {
        lastAlertTimestampByDomain.clear()
    }
}
