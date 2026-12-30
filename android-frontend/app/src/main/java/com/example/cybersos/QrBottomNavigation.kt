package com.example.cybersos

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

internal enum class QrBottomTab(
    val itemId: Int,
    val iconId: Int,
    val labelId: Int,
    val destination: Class<out Activity>
) {
    HOME(R.id.qrNavHome, R.id.qrNavHomeIcon, R.id.qrNavHomeLabel, QRDashboardActivity::class.java),
    SCAN(R.id.qrNavScan, R.id.qrNavScanIcon, R.id.qrNavScanLabel, QRScannerActivity::class.java),
    HISTORY(R.id.qrNavHistory, R.id.qrNavHistoryIcon, R.id.qrNavHistoryLabel, QRHistoryActivity::class.java),
    SETTINGS(
        R.id.qrNavSettings,
        R.id.qrNavSettingsIcon,
        R.id.qrNavSettingsLabel,
        QRScannerSettingsActivity::class.java
    )
}

internal object QrBottomNavigation {
    fun bind(
        activity: AppCompatActivity,
        selectedTab: QrBottomTab,
        navigationGuard: QrNavigationGuard
    ) {
        val navigation = activity.findViewById<android.view.View>(R.id.qrBottomNavigation)
            ?: return
        val selectedColor = activity.getColor(R.color.qr_primary)
        val inactiveColor = activity.getColor(R.color.qr_nav_inactive)

        QrBottomTab.entries.forEach { tab ->
            val isSelected = tab == selectedTab
            navigation.findViewById<ImageView>(tab.iconId).imageTintList =
                ColorStateList.valueOf(if (isSelected) selectedColor else inactiveColor)
            navigation.findViewById<TextView>(tab.labelId).setTextColor(
                if (isSelected) selectedColor else inactiveColor
            )
            navigation.findViewById<android.view.View>(tab.itemId).setOnClickListener {
                if (tab.destination.isInstance(activity)) return@setOnClickListener
                val intent = Intent(activity, tab.destination).addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                navigationGuard.navigate(activity, intent)
            }
        }
    }
}
