package com.example.cybersos

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.io.IOException

class QRScannerSettingsActivity : AppCompatActivity() {

    private lateinit var settingsRepository: QrScannerSettingsRepository
    private lateinit var settingsRoot: View
    private val switches = mutableMapOf<QrScannerPreference, SwitchMaterial>()
    private var currentPreferences = QrScannerPreferences()
    private var applyingPreferences = false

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_scanner_settings)

        settingsRepository = QrScannerSettingsRepository.getInstance(applicationContext)
        settingsRoot = findViewById(R.id.qrSettingsRoot)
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
            if (preference == QrScannerPreference.RISK_WARNING_NOTIFICATIONS &&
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
        currentPreferences = preferences
        applyingPreferences = true
        setChecked(QrScannerPreference.FLASHLIGHT_DEFAULT, preferences.flashlightDefault)
        setChecked(QrScannerPreference.SCAN_SOUND, preferences.scanSound)
        setChecked(QrScannerPreference.VIBRATION, preferences.vibration)
        setChecked(QrScannerPreference.AUTOMATIC_SCANNING, preferences.automaticScanning)
        setChecked(
            QrScannerPreference.RISK_WARNING_NOTIFICATIONS,
            preferences.riskWarningNotifications
        )
        setChecked(
            QrScannerPreference.SHOW_SECURITY_RECOMMENDATIONS,
            preferences.showSecurityRecommendations
        )
        setChecked(QrScannerPreference.SAVE_SCAN_HISTORY, preferences.saveScanHistory)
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
        QrScannerPreference.SHOW_SECURITY_RECOMMENDATIONS ->
            values.showSecurityRecommendations
        QrScannerPreference.SAVE_SCAN_HISTORY -> values.saveScanHistory
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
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
    }

    private fun showAboutDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.qr_settings_app_name)
            .setMessage(getString(R.string.qr_settings_about_message, BuildConfig.VERSION_NAME))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showSettingsError() {
        if (!isFinishing && !isDestroyed) {
            Snackbar.make(settingsRoot, R.string.qr_settings_storage_error, Snackbar.LENGTH_LONG)
                .show()
        }
    }

    private companion object {
        const val TAG = "QRScannerSettings"
    }
}
