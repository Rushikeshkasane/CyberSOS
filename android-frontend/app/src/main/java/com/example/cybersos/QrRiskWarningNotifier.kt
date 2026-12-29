package com.example.cybersos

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

internal object QrRiskWarningNotifier {
    private const val CHANNEL_ID = "qr_risk_warnings"

    fun notifyForAnalysis(
        context: Context,
        analysis: QrContentAnalysis,
        scanEventId: String
    ) {
        val risk = analysis.riskAssessment
        if (risk.level == QrRiskLevel.LOW ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED)
        ) {
            return
        }

        createNotificationChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.qr_settings_notification_title))
            .setContentText(
                context.getString(
                    R.string.qr_settings_notification_message,
                    risk.level.name,
                    risk.score
                )
            )
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    context.getString(
                        R.string.qr_settings_notification_message,
                        risk.level.name,
                        risk.score
                    )
                )
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(scanEventId.hashCode(), notification)
        } catch (error: SecurityException) {
            Log.w(TAG, "Notification permission is no longer available", error)
        }
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.qr_settings_notification_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    private const val TAG = "QrRiskNotifier"
}
