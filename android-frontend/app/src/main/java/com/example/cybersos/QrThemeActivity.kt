package com.example.cybersos

import android.os.Bundle
import android.util.Log
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.IOException

abstract class QrThemeActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        delegate.localNightMode = QrThemeController.resolveMode(this).toAppCompatNightMode()
        super.onCreate(savedInstanceState)
        val isDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }
}

internal object QrThemeController {
    @Volatile
    private var cachedMode: QrThemeMode? = null

    fun resolveMode(activity: AppCompatActivity): QrThemeMode =
        cachedMode ?: synchronized(this) {
            cachedMode ?: try {
                runBlocking(Dispatchers.IO) {
                    QrScannerSettingsRepository.getInstance(activity.applicationContext)
                        .preferences
                        .first()
                        .themeMode
                }.also { cachedMode = it }
            } catch (error: IOException) {
                Log.e(TAG, "Could not read the saved QR appearance preference", error)
                QrThemeMode.SYSTEM.also { cachedMode = it }
            } catch (error: IllegalStateException) {
                Log.e(TAG, "Could not read the saved QR appearance preference", error)
                QrThemeMode.SYSTEM.also { cachedMode = it }
            }
        }

    fun rememberMode(mode: QrThemeMode) {
        cachedMode = mode
    }

    private const val TAG = "QrThemeController"
}

internal fun QrThemeMode.toAppCompatNightMode(): Int = when (this) {
    QrThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
    QrThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
    QrThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
}
