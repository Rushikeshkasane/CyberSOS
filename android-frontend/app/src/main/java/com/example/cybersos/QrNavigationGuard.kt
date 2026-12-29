package com.example.cybersos

import android.app.Activity
import android.content.Intent

internal class QrNavigationGuard {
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
