package com.example.cybersos.security.automatic

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.cybersos.R
import com.example.cybersos.security.engine.ThreatLevel

internal object AutomaticThreatWarningNotifier {
    private const val CHANNEL_ID = "automatic_threat_warnings"
    private const val WARNING_NOTIFICATION_ID = 7119
    private const val TAG = "CLSENotification"

    fun show(context: Context, threatLevel: ThreatLevel) {
        if (threatLevel != ThreatLevel.SUSPICIOUS &&
            threatLevel != ThreatLevel.MALICIOUS
        ) {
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
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(context.getString(R.string.auto_detection_warning_title))
                .setContentText(context.getString(R.string.auto_detection_warning_message))
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText(context.getString(R.string.auto_detection_warning_message))
                )
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            NotificationManagerCompat.from(context)
                .notify(WARNING_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            Log.w(TAG, "Could not post a warning because notification access changed.")
        } catch (_: IllegalArgumentException) {
            Log.w(TAG, "Could not post an automatic-detection warning.")
        }
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.auto_detection_warning_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }
}
