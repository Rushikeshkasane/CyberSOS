package com.example.cybersos.evidencevault.ui

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.cybersos.R

internal class VaultNavigationGuard {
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

internal enum class VaultBottomTab(
    val itemId: Int,
    val iconId: Int,
    val labelId: Int,
    val destination: Class<out Activity>
) {
    VAULT(
        R.id.evNavVault,
        R.id.evNavVaultIcon,
        R.id.evNavVaultLabel,
        EvidenceVaultDashboardActivity::class.java
    ),
    LIBRARY(
        R.id.evNavLibrary,
        R.id.evNavLibraryIcon,
        R.id.evNavLibraryLabel,
        EvidenceLibraryActivity::class.java
    ),
    INCIDENTS(
        R.id.evNavIncidents,
        R.id.evNavIncidentsIcon,
        R.id.evNavIncidentsLabel,
        IncidentManagementActivity::class.java
    ),
    CUSTODY(
        R.id.evNavCustody,
        R.id.evNavCustodyIcon,
        R.id.evNavCustodyLabel,
        ChainOfCustodyActivity::class.java
    ),
    EXPORT(
        R.id.evNavExport,
        R.id.evNavExportIcon,
        R.id.evNavExportLabel,
        EvidenceExportActivity::class.java
    )
}

internal object EvidenceVaultBottomNavigation {
    fun bind(
        activity: AppCompatActivity,
        selectedTab: VaultBottomTab,
        navigationGuard: VaultNavigationGuard
    ) {
        val navRoot = activity.findViewById<View>(R.id.evBottomNavigation) ?: return
        val activeColor = activity.getColor(R.color.ev_primary_blue)
        val inactiveColor = activity.getColor(R.color.ev_text_secondary)

        VaultBottomTab.entries.forEach { tab ->
            val isSelected = tab == selectedTab
            val icon = navRoot.findViewById<ImageView>(tab.iconId)
            val label = navRoot.findViewById<TextView>(tab.labelId)
            icon.imageTintList = ColorStateList.valueOf(if (isSelected) activeColor else inactiveColor)
            label.setTextColor(if (isSelected) activeColor else inactiveColor)
            label.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)

            navRoot.findViewById<View>(tab.itemId).setOnClickListener {
                if (tab.destination.isInstance(activity)) return@setOnClickListener
                val intent = Intent(activity, tab.destination).addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                navigationGuard.navigate(activity, intent)
            }
        }
    }
}
