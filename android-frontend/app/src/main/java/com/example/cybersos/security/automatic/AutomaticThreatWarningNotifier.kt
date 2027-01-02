package com.example.cybersos.security.automatic

import android.Manifest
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
import com.example.cybersos.security.engine.ThreatLevel
import com.example.cybersos.security.engine.ThreatResult

internal object AutomaticThreatWarningNotifier {
    private const val CHANNEL_ID = "automatic_threat_warnings_v2"
    private const val TAG = "CLSENotification"

    fun show(context: Context, threatResult: ThreatResult, packageName: String, threatId: String) {
        val threatLevel = threatResult.threatLevel
        if (threatLevel != ThreatLevel.SUSPICIOUS && threatLevel != ThreatLevel.MALICIOUS) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return

        try {
            createNotificationChannel(context)

            val appName = NotificationAppUtils.getAppLabel(context, packageName)
            val intent = Intent(context, NotificationThreatDetailActivity::class.java).apply {
                putExtra("threat_id", threatId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getActivity(context, threatId.hashCode(), intent, pendingIntentFlags)

            val (title, priority) = if (threatLevel == ThreatLevel.MALICIOUS) {
                Pair("🛑 Malicious Threat Detected ($appName)", NotificationCompat.PRIORITY_MAX)
            } else {
                Pair("⚠️ Suspicious Threat Detected ($appName)", NotificationCompat.PRIORITY_HIGH)
            }

            val reasonText = threatResult.reasons.firstOrNull() ?: "Matched local security rules."
            val contentText = "Source: $appName • $reasonText"

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield_warning)
                .setContentTitle(title)
                .setContentText(contentText)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("$contentText\n\nRecommended Action:\n${threatResult.recommendedAction}")
                )
                .setAutoCancel(true)
                .setPriority(priority)
                .setContentIntent(pendingIntent)
                .build()

            val notificationId = threatId.hashCode()
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            Log.w(TAG, "Could not post a warning because notification access changed.")
        } catch (_: IllegalArgumentException) {
            Log.w(TAG, "Could not post an automatic-detection warning.")
        }
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.auto_detection_warning_channel),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.auto_detection_warning_channel)
            enableVibration(true)
            enableLights(true)
        }
        manager.createNotificationChannel(channel)
    }
}
