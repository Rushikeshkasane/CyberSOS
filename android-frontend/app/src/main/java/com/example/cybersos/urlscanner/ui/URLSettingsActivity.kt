package com.example.cybersos.urlscanner.ui

import android.os.Bundle
import android.widget.ImageButton
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.QrScannerSettingsRepository
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.QrThemeController
import com.example.cybersos.QrThemeMode
import com.example.cybersos.R
import com.example.cybersos.AuthSessionController
import com.example.cybersos.urlscanner.repository.UrlScanHistoryRepository
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class URLSettingsActivity : QrThemeActivity() {

    private lateinit var settingsRepository: QrScannerSettingsRepository
    private lateinit var historyRepository: UrlScanHistoryRepository

    private lateinit var btnBack: ImageButton
    private lateinit var rgThemeOptions: RadioGroup
    private lateinit var rbLight: RadioButton
    private lateinit var rbDark: RadioButton
    private lateinit var rbSystem: RadioButton
    private lateinit var btnClearHistory: AppCompatButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_url_settings)

        settingsRepository = QrScannerSettingsRepository.getInstance(applicationContext)
        historyRepository = UrlScanHistoryRepository.getInstance(applicationContext)

        btnBack = findViewById(R.id.btnUrlSettingsBack)
        rgThemeOptions = findViewById(R.id.rgUrlThemeOptions)
        rbLight = findViewById(R.id.rbUrlThemeLight)
        rbDark = findViewById(R.id.rbUrlThemeDark)
        rbSystem = findViewById(R.id.rbUrlThemeSystem)
        btnClearHistory = findViewById(R.id.btnUrlSettingsClearHistory)

        btnBack.setOnClickListener { finish() }
        findViewById<AppCompatButton>(R.id.btnUrlSettingsLogout).setOnClickListener {
            AuthSessionController.confirmLogout(this)
        }

        btnClearHistory.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.url_history_clear_all_title)
                .setMessage(R.string.url_history_clear_all_message)
                .setNegativeButton(R.string.url_history_clear_cancel, null)
                .setPositiveButton(R.string.url_history_clear_confirm) { _, _ ->
                    historyRepository.clearAll(onComplete = {
                        Toast.makeText(this, R.string.url_settings_history_cleared, Toast.LENGTH_SHORT).show()
                    }, onError = {
                        Toast.makeText(this, R.string.url_history_clear_error, Toast.LENGTH_SHORT).show()
                    })
                }
                .show()
        }

        lifecycleScope.launch {
            val currentMode = settingsRepository.preferences.first().themeMode
            when (currentMode) {
                QrThemeMode.LIGHT -> rbLight.isChecked = true
                QrThemeMode.DARK -> rbDark.isChecked = true
                QrThemeMode.SYSTEM -> rbSystem.isChecked = true
            }

            rgThemeOptions.setOnCheckedChangeListener { _, checkedId ->
                val newMode = when (checkedId) {
                    R.id.rbUrlThemeLight -> QrThemeMode.LIGHT
                    R.id.rbUrlThemeDark -> QrThemeMode.DARK
                    else -> QrThemeMode.SYSTEM
                }
                lifecycleScope.launch {
                    settingsRepository.setThemeMode(newMode)
                    QrThemeController.rememberMode(newMode)
                    recreate()
                }
            }
        }
    }
}
