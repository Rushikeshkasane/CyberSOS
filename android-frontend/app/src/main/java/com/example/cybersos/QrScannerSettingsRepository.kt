package com.example.cybersos

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal enum class QrThemeMode(val storageValue: String) {
    LIGHT("light"),
    DARK("dark"),
    SYSTEM("system");

    companion object {
        fun fromStorageValue(value: String?): QrThemeMode =
            entries.firstOrNull { it.storageValue == value } ?: SYSTEM
    }
}

internal data class QrScannerPreferences(
    val flashlightDefault: Boolean = false,
    val scanSound: Boolean = true,
    val vibration: Boolean = true,
    val automaticScanning: Boolean = false,
    val riskWarningNotifications: Boolean = false,
    val automaticNotificationDetection: Boolean = false,
    val showSecurityRecommendations: Boolean = true,
    val saveScanHistory: Boolean = true,
    val themeMode: QrThemeMode = QrThemeMode.SYSTEM
)

internal enum class QrScannerPreference {
    FLASHLIGHT_DEFAULT,
    SCAN_SOUND,
    VIBRATION,
    AUTOMATIC_SCANNING,
    RISK_WARNING_NOTIFICATIONS,
    AUTOMATIC_NOTIFICATION_DETECTION,
    SHOW_SECURITY_RECOMMENDATIONS,
    SAVE_SCAN_HISTORY
}

private val Context.qrScannerDataStore by preferencesDataStore(name = "qr_scanner_preferences")

internal class QrScannerSettingsRepository private constructor(context: Context) {
    private val dataStore = context.applicationContext.qrScannerDataStore

    val preferences: Flow<QrScannerPreferences> = dataStore.data.map { values ->
        QrScannerPreferences(
            flashlightDefault = values[FLASHLIGHT_DEFAULT] ?: false,
            scanSound = values[SCAN_SOUND] ?: true,
            vibration = values[VIBRATION] ?: true,
            automaticScanning = values[AUTOMATIC_SCANNING] ?: false,
            riskWarningNotifications = values[RISK_WARNING_NOTIFICATIONS] ?: false,
            automaticNotificationDetection =
                values[AUTOMATIC_NOTIFICATION_DETECTION] ?: false,
            showSecurityRecommendations = values[SHOW_SECURITY_RECOMMENDATIONS] ?: true,
            saveScanHistory = values[SAVE_SCAN_HISTORY] ?: true,
            themeMode = QrThemeMode.fromStorageValue(values[THEME_MODE])
        )
    }

    suspend fun setPreference(preference: QrScannerPreference, enabled: Boolean) {
        dataStore.edit { values ->
            when (preference) {
                QrScannerPreference.FLASHLIGHT_DEFAULT -> values[FLASHLIGHT_DEFAULT] = enabled
                QrScannerPreference.SCAN_SOUND -> values[SCAN_SOUND] = enabled
                QrScannerPreference.VIBRATION -> values[VIBRATION] = enabled
                QrScannerPreference.AUTOMATIC_SCANNING -> values[AUTOMATIC_SCANNING] = enabled
                QrScannerPreference.RISK_WARNING_NOTIFICATIONS ->
                    values[RISK_WARNING_NOTIFICATIONS] = enabled
                QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION ->
                    values[AUTOMATIC_NOTIFICATION_DETECTION] = enabled
                QrScannerPreference.SHOW_SECURITY_RECOMMENDATIONS ->
                    values[SHOW_SECURITY_RECOMMENDATIONS] = enabled
                QrScannerPreference.SAVE_SCAN_HISTORY -> values[SAVE_SCAN_HISTORY] = enabled
            }
        }
    }

    suspend fun setThemeMode(mode: QrThemeMode) {
        dataStore.edit { values -> values[THEME_MODE] = mode.storageValue }
    }

    companion object {
        private val FLASHLIGHT_DEFAULT = booleanPreferencesKey("flashlight_default")
        private val SCAN_SOUND = booleanPreferencesKey("scan_sound")
        private val VIBRATION = booleanPreferencesKey("vibration")
        private val AUTOMATIC_SCANNING = booleanPreferencesKey("automatic_scanning")
        private val RISK_WARNING_NOTIFICATIONS =
            booleanPreferencesKey("risk_warning_notifications")
        private val AUTOMATIC_NOTIFICATION_DETECTION =
            booleanPreferencesKey("automatic_notification_detection")
        private val SHOW_SECURITY_RECOMMENDATIONS =
            booleanPreferencesKey("show_security_recommendations")
        private val SAVE_SCAN_HISTORY = booleanPreferencesKey("save_scan_history")
        private val THEME_MODE = stringPreferencesKey("theme_mode")

        @Volatile
        private var instance: QrScannerSettingsRepository? = null

        fun getInstance(context: Context): QrScannerSettingsRepository =
            instance ?: synchronized(this) {
                instance ?: QrScannerSettingsRepository(context.applicationContext)
                    .also { instance = it }
            }
    }
}
