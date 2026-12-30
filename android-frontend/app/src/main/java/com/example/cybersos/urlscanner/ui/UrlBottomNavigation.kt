package com.example.cybersos.urlscanner.ui

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.cybersos.R

internal class UrlNavigationGuard {
    private var navigationPending = false

    fun navigate(
        activity: Activity,
        intent: Intent,
        finishCurrent: Boolean = false
    ): Boolean {
        if (navigationPending || activity.isFinishing || activity.isDestroyed) return false
        navigationPending = true
        activity.startActivity(intent)
        if (finishCurrent) activity.finish()
        return true
    }

    fun reset() {
        navigationPending = false
    }
}

internal enum class UrlBottomTab(
    val itemId: Int,
    val iconId: Int,
    val labelId: Int,
    val destination: Class<out Activity>
) {
    HOME(R.id.urlNavHome, R.id.urlNavHomeIcon, R.id.urlNavHomeLabel, URLDashboardActivity::class.java),
    HISTORY(R.id.urlNavHistory, R.id.urlNavHistoryIcon, R.id.urlNavHistoryLabel, URLHistoryActivity::class.java),
    SETTINGS(R.id.urlNavSettings, R.id.urlNavSettingsIcon, R.id.urlNavSettingsLabel, URLSettingsActivity::class.java)
}

internal object UrlBottomNavigation {
    fun bind(
        activity: AppCompatActivity,
        selectedTab: UrlBottomTab,
        navigationGuard: UrlNavigationGuard
    ) {
        val navigation = activity.findViewById<android.view.View>(R.id.urlBottomNavigation)
            ?: return
        val selectedColor = activity.getColor(R.color.url_primary)
        val inactiveColor = activity.getColor(R.color.url_text_secondary)

        UrlBottomTab.entries.forEach { tab ->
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
