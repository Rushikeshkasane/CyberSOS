package com.example.cybersos.security.automatic

import android.content.Context
import android.graphics.drawable.Drawable
import java.util.Locale

internal object NotificationAppUtils {
    fun getAppLabel(context: Context, packageName: String): String {
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            when (packageName) {
                "com.whatsapp" -> "WhatsApp"
                "com.google.android.gm" -> "Gmail"
                "com.google.android.apps.messaging" -> "Messages"
                "org.telegram.messenger" -> "Telegram"
                else -> packageName.substringAfterLast('.')
                    .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
            }
        }
    }

    fun getAppIcon(context: Context, packageName: String): Drawable? {
        return try {
            val pm = context.packageManager
            pm.getApplicationIcon(packageName)
        } catch (_: Exception) {
            null
        }
    }
}
