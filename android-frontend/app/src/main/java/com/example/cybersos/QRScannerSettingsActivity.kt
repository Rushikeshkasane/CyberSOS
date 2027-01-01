package com.example.cybersos

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.ImageButton
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.security.automatic.NotificationListenerAccess
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.io.IOException

class QRScannerSettingsActivity : QrThemeActivity() {

    private val navigationGuard = QrNavigationGuard()
    private lateinit var settingsRepository: QrScannerSettingsRepository
    private lateinit var settingsRoot: View
    private lateinit var themeModeGroup: RadioGroup
    private val switches = mutableMapOf<QrScannerPreference, SwitchMaterial>()
    private var currentPreferences = QrScannerPreferences()
    private var applyingPreferences = false
    private var pendingListenerAccessEnable = false
    private var pendingWarningSettingsEnable = false

    private val requestNotificationsPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            persistPreference(QrScannerPreference.RISK_WARNING_NOTIFICATIONS, true)
        } else {
            currentPreferences = currentPreferences.copy(riskWarningNotifications = false)
            setSwitchSilently(QrScannerPreference.RISK_WARNING_NOTIFICATIONS, false)
            persistPreference(QrScannerPreference.RISK_WARNING_NOTIFICATIONS, false)
            Toast.makeText(
                this,
                R.string.qr_settings_notifications_denied,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val requestAutomaticWarningPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (NotificationListenerAccess.isGranted(this) &&
                NotificationListenerAccess.canPostWarnings(this)
            ) {
                persistPreference(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, true)
            } else if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
                pendingWarningSettingsEnable = true
                openAppNotificationSettings()
            } else {
                Toast.makeText(
                    this,
                    R.string.auto_detection_access_denied,
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            currentPreferences = currentPreferences.copy(automaticNotificationDetection = false)
            setSwitchSilently(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, false)
            Toast.makeText(
                this,
                R.string.auto_detection_warning_permission_denied,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_scanner_settings)
        QrBottomNavigation.bind(this, QrBottomTab.SETTINGS, navigationGuard)

        settingsRepository = QrScannerSettingsRepository.getInstance(applicationContext)
        settingsRoot = findViewById(R.id.qrSettingsRoot)
        themeModeGroup = findViewById(R.id.qrThemeModeGroup)
        val themeButtonTint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(getColor(R.color.qr_primary), getColor(R.color.qr_nav_inactive))
        )
        listOf(R.id.qrThemeLight, R.id.qrThemeDark, R.id.qrThemeSystem).forEach { id ->
            findViewById<RadioButton>(id).buttonTintList = themeButtonTint
        }
        themeModeGroup.setOnCheckedChangeListener { _, checkedId ->
            if (applyingPreferences) return@setOnCheckedChangeListener
            val mode = when (checkedId) {
                R.id.qrThemeLight -> QrThemeMode.LIGHT
                R.id.qrThemeDark -> QrThemeMode.DARK
                R.id.qrThemeSystem -> QrThemeMode.SYSTEM
                else -> return@setOnCheckedChangeListener
            }
            selectThemeMode(mode)
        }
        findViewById<ImageButton>(R.id.btnQrSettingsBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.tvQrSettingsVersion).text =
            getString(R.string.qr_settings_app_version, BuildConfig.VERSION_NAME)

        bindPreferenceRow(
            R.id.settingFlashlight,
            QrScannerPreference.FLASHLIGHT_DEFAULT,
            R.string.qr_settings_flashlight,
            R.string.qr_settings_flashlight_summary
        )
        bindPreferenceRow(
            R.id.settingScanSound,
            QrScannerPreference.SCAN_SOUND,
            R.string.qr_settings_sound,
            R.string.qr_settings_sound_summary
        )
        bindPreferenceRow(
            R.id.settingVibration,
            QrScannerPreference.VIBRATION,
            R.string.qr_settings_vibration,
            R.string.qr_settings_vibration_summary
        )
        bindPreferenceRow(
            R.id.settingAutomatic,
            QrScannerPreference.AUTOMATIC_SCANNING,
            R.string.qr_settings_automatic,
            R.string.qr_settings_automatic_summary
        )
        bindPreferenceRow(
            R.id.settingRiskNotifications,
            QrScannerPreference.RISK_WARNING_NOTIFICATIONS,
            R.string.qr_settings_risk_notifications,
            R.string.qr_settings_risk_notifications_summary
        )
        bindPreferenceRow(
            R.id.settingAutomaticNotificationDetection,
            QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION,
            R.string.auto_detection_toggle_title,
            R.string.auto_detection_toggle_summary
        )
        findViewById<AppCompatButton>(R.id.btnNotificationAccessSettings)
            .setOnClickListener { openNotificationAccessSettings() }
        updateNotificationAccessStatus()
        bindPreferenceRow(
            R.id.settingRecommendations,
            QrScannerPreference.SHOW_SECURITY_RECOMMENDATIONS,
            R.string.qr_settings_recommendations,
            R.string.qr_settings_recommendations_summary
        )
        bindPreferenceRow(
            R.id.settingSaveHistory,
            QrScannerPreference.SAVE_SCAN_HISTORY,
            R.string.qr_settings_save_history,
            R.string.qr_settings_save_history_summary
        )
        findViewById<AppCompatButton>(R.id.btnQrSettingsClearHistory).setOnClickListener {
            confirmClearHistory()
        }
        findViewById<AppCompatButton>(R.id.btnQrSettingsAbout).setOnClickListener {
            showAboutDialog()
        }
        findViewById<AppCompatButton>(R.id.btnQrSettingsLogout).setOnClickListener {
            AuthSessionController.confirmLogout(this)
        }

        lifecycleScope.launch {
            try {
                settingsRepository.preferences.collect(::applyPreferences)
            } catch (error: IOException) {
                Log.e(TAG, "Could not read QR scanner preferences", error)
                showSettingsError()
            }
        }
    }

    private fun bindPreferenceRow(
        rowId: Int,
        preference: QrScannerPreference,
        titleId: Int,
        summaryId: Int
    ) {
        val row = findViewById<View>(rowId)
        row.findViewById<TextView>(R.id.tvQrSettingTitle).setText(titleId)
        row.findViewById<TextView>(R.id.tvQrSettingSummary).setText(summaryId)
        val preferenceSwitch = row.findViewById<SwitchMaterial>(R.id.switchQrSetting)
        switches[preference] = preferenceSwitch
        preferenceSwitch.contentDescription = getString(titleId)
        preferenceSwitch.setOnCheckedChangeListener { _, checked ->
            if (applyingPreferences) return@setOnCheckedChangeListener
            if (preference == QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION &&
                checked
            ) {
                requestAutomaticDetectionEnable()
            } else if (preference == QrScannerPreference.RISK_WARNING_NOTIFICATIONS &&
                checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                persistPreference(preference, checked)
            }
        }
    }

    private fun applyPreferences(preferences: QrScannerPreferences) {
        val notificationDetectionUnavailable =
            preferences.automaticNotificationDetection &&
                (!NotificationListenerAccess.isGranted(this) ||
                    !NotificationListenerAccess.canPostWarnings(this))
        currentPreferences = if (notificationDetectionUnavailable) {
            preferences.copy(automaticNotificationDetection = false)
        } else {
            preferences
        }
        val effectivePreferences = currentPreferences
        applyingPreferences = true
        setChecked(QrScannerPreference.FLASHLIGHT_DEFAULT, effectivePreferences.flashlightDefault)
        setChecked(QrScannerPreference.SCAN_SOUND, effectivePreferences.scanSound)
        setChecked(QrScannerPreference.VIBRATION, effectivePreferences.vibration)
        setChecked(QrScannerPreference.AUTOMATIC_SCANNING, effectivePreferences.automaticScanning)
        setChecked(
            QrScannerPreference.RISK_WARNING_NOTIFICATIONS,
            effectivePreferences.riskWarningNotifications
        )
        setChecked(
            QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION,
            effectivePreferences.automaticNotificationDetection
        )
        setChecked(
            QrScannerPreference.SHOW_SECURITY_RECOMMENDATIONS,
            effectivePreferences.showSecurityRecommendations
        )
        setChecked(QrScannerPreference.SAVE_SCAN_HISTORY, effectivePreferences.saveScanHistory)
        QrThemeController.rememberMode(effectivePreferences.themeMode)
        themeModeGroup.check(
            when (effectivePreferences.themeMode) {
                QrThemeMode.LIGHT -> R.id.qrThemeLight
                QrThemeMode.DARK -> R.id.qrThemeDark
                QrThemeMode.SYSTEM -> R.id.qrThemeSystem
            }
        )
        applyingPreferences = false
        if (notificationDetectionUnavailable) {
            persistPreference(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, false)
        }
    }

    private fun selectThemeMode(mode: QrThemeMode) {
        if (mode == currentPreferences.themeMode) return
        lifecycleScope.launch {
            try {
                settingsRepository.setThemeMode(mode)
                currentPreferences = currentPreferences.copy(themeMode = mode)
                QrThemeController.rememberMode(mode)
                delegate.localNightMode = mode.toAppCompatNightMode()
            } catch (error: IOException) {
                Log.e(TAG, "Could not save QR appearance preference", error)
                restoreThemeSelection()
                showSettingsError()
            } catch (error: IllegalStateException) {
                Log.e(TAG, "Could not save QR appearance preference", error)
                restoreThemeSelection()
                showSettingsError()
            }
        }
    }

    private fun restoreThemeSelection() {
        applyingPreferences = true
        themeModeGroup.check(
            when (currentPreferences.themeMode) {
                QrThemeMode.LIGHT -> R.id.qrThemeLight
                QrThemeMode.DARK -> R.id.qrThemeDark
                QrThemeMode.SYSTEM -> R.id.qrThemeSystem
            }
        )
        applyingPreferences = false
    }

    private fun setChecked(preference: QrScannerPreference, checked: Boolean) {
        switches.getValue(preference).isChecked = checked
    }

    private fun setSwitchSilently(preference: QrScannerPreference, checked: Boolean) {
        applyingPreferences = true
        setChecked(preference, checked)
        applyingPreferences = false
    }

    private fun persistPreference(preference: QrScannerPreference, checked: Boolean) {
        lifecycleScope.launch {
            try {
                settingsRepository.setPreference(preference, checked)
            } catch (error: IOException) {
                Log.e(TAG, "Could not save QR scanner preference: $preference", error)
                setSwitchSilently(preference, preferenceValue(preference, currentPreferences))
                showSettingsError()
            } catch (error: IllegalStateException) {
                Log.e(TAG, "Could not save QR scanner preference: $preference", error)
                setSwitchSilently(preference, preferenceValue(preference, currentPreferences))
                showSettingsError()
            }
        }
    }

    private fun preferenceValue(
        preference: QrScannerPreference,
        values: QrScannerPreferences
    ): Boolean = when (preference) {
        QrScannerPreference.FLASHLIGHT_DEFAULT -> values.flashlightDefault
        QrScannerPreference.SCAN_SOUND -> values.scanSound
        QrScannerPreference.VIBRATION -> values.vibration
        QrScannerPreference.AUTOMATIC_SCANNING -> values.automaticScanning
        QrScannerPreference.RISK_WARNING_NOTIFICATIONS -> values.riskWarningNotifications
        QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION ->
            values.automaticNotificationDetection
        QrScannerPreference.SHOW_SECURITY_RECOMMENDATIONS ->
            values.showSecurityRecommendations
        QrScannerPreference.SAVE_SCAN_HISTORY -> values.saveScanHistory
    }

    private fun requestAutomaticDetectionEnable() {
        if (!NotificationListenerAccess.isGranted(this)) {
            pendingListenerAccessEnable = true
            setSwitchSilently(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, false)
            openNotificationAccessSettings()
            return
        }
        requestWarningPermissionOrEnable()
    }

    private fun requestWarningPermissionOrEnable() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestAutomaticWarningPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            pendingWarningSettingsEnable = true
            openAppNotificationSettings()
        } else {
            persistPreference(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, true)
        }
    }

    private fun openAppNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
        }
        try {
            startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            pendingWarningSettingsEnable = false
            Log.w(TAG, "App notification settings are unavailable.", error)
            Toast.makeText(
                this,
                R.string.auto_detection_warning_permission_denied,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openNotificationAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (error: ActivityNotFoundException) {
            pendingListenerAccessEnable = false
            setSwitchSilently(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, false)
            Log.w(TAG, "Notification access settings are unavailable.", error)
            Toast.makeText(
                this,
                R.string.auto_detection_settings_unavailable,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun updateNotificationAccessStatus(
        granted: Boolean = NotificationListenerAccess.isGranted(this)
    ) {
        findViewById<TextView>(R.id.tvNotificationAccessStatus).setText(
            when {
                !granted -> R.string.auto_detection_access_not_granted
                !NotificationListenerAccess.canPostWarnings(this) ->
                    R.string.auto_detection_warning_notifications_disabled
                else -> R.string.auto_detection_access_granted
            }
        )
    }

    private fun confirmClearHistory() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.qr_settings_clear_history_title)
            .setMessage(R.string.qr_settings_clear_history_message)
            .setNegativeButton(R.string.qr_history_delete_cancel, null)
            .setPositiveButton(R.string.qr_history_clear_all_confirm) { _, _ ->
                QrScanHistoryRepository.getInstance(applicationContext).clearAll(
                    onComplete = {
                        Snackbar.make(
                            settingsRoot,
                            R.string.qr_settings_history_cleared,
                            Snackbar.LENGTH_SHORT
                        ).show()
                    },
                    onError = {
                        Snackbar.make(
                            settingsRoot,
                            R.string.qr_settings_clear_failed,
                            Snackbar.LENGTH_LONG
                        ).show()
                    }
                )
            }
            .show()
            .applyQrColors(this, R.color.qr_danger)
    }

    private fun showAboutDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.qr_settings_app_name)
            .setMessage(getString(R.string.qr_settings_about_message, BuildConfig.VERSION_NAME))
            .setPositiveButton(android.R.string.ok, null)
            .show()
            .applyQrColors(this)
    }

    private fun showSettingsError() {
        if (!isFinishing && !isDestroyed) {
            Snackbar.make(settingsRoot, R.string.qr_settings_storage_error, Snackbar.LENGTH_LONG)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
        if (!::settingsRepository.isInitialized) return

        val accessGranted = NotificationListenerAccess.isGranted(this)
        updateNotificationAccessStatus(accessGranted)
        if (pendingListenerAccessEnable) {
            pendingListenerAccessEnable = false
            if (accessGranted) {
                requestWarningPermissionOrEnable()
            } else {
                setSwitchSilently(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, false)
                Toast.makeText(
                    this,
                    R.string.auto_detection_access_denied,
                    Toast.LENGTH_LONG
                ).show()
            }
        } else if (pendingWarningSettingsEnable) {
            pendingWarningSettingsEnable = false
            if (accessGranted && NotificationListenerAccess.canPostWarnings(this)) {
                persistPreference(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, true)
            } else {
                Toast.makeText(
                    this,
                    if (accessGranted) R.string.auto_detection_warning_permission_denied
                    else R.string.auto_detection_access_denied,
                    Toast.LENGTH_LONG
                ).show()
            }
        } else if (
            currentPreferences.automaticNotificationDetection &&
            (!accessGranted || !NotificationListenerAccess.canPostWarnings(this))
        ) {
            currentPreferences = currentPreferences.copy(automaticNotificationDetection = false)
            setSwitchSilently(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, false)
            persistPreference(QrScannerPreference.AUTOMATIC_NOTIFICATION_DETECTION, false)
            if (accessGranted) {
                Toast.makeText(
                    this,
                    R.string.auto_detection_warning_permission_denied,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private companion object {
        const val TAG = "QRScannerSettings"
    }
}
