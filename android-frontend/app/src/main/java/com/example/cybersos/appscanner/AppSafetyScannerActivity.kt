package com.example.cybersos.appscanner

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppSafetyScannerActivity : AppCompatActivity() {

    private lateinit var installedAppScanner: InstalledAppScanner
    private lateinit var apkFileScanner: ApkFileScanner
    private lateinit var repository: AppScanRepository

    private lateinit var btnScanAll: AppCompatButton
    private lateinit var btnScanApk: AppCompatButton
    private lateinit var layoutProgress: View
    private lateinit var tvProgress: TextView
    private lateinit var pbProgress: ProgressBar

    private lateinit var etSearch: EditText
    private lateinit var tvCount: TextView
    private lateinit var layoutLoading: View
    private lateinit var layoutError: View
    private lateinit var tvEmpty: TextView
    private lateinit var listContainer: LinearLayout

    private var allApps: List<InstalledAppSummary> = emptyList()
    private var isScanning = false

    private val apkPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scanSelectedApk(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_NO
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_safety_scanner)
        applyLightSystemBars()

        installedAppScanner = InstalledAppScanner(applicationContext)
        apkFileScanner = ApkFileScanner(applicationContext)
        repository = AppScanRepository.getInstance(applicationContext)

        findViewById<ImageButton>(R.id.btnAppScannerBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnAppScannerHistory).setOnClickListener {
            startActivity(Intent(this, AppScanHistoryActivity::class.java))
        }

        btnScanAll = findViewById(R.id.btnScanAllApps)
        btnScanApk = findViewById(R.id.btnScanApkFile)
        layoutProgress = findViewById(R.id.layoutAppScanProgress)
        tvProgress = findViewById(R.id.tvAppScanProgressText)
        pbProgress = findViewById(R.id.pbAppScanProgress)

        etSearch = findViewById(R.id.etSearchInstalledApps)
        tvCount = findViewById(R.id.tvVisibleAppsCount)
        layoutLoading = findViewById(R.id.layoutInstalledAppsLoading)
        layoutError = findViewById(R.id.layoutInstalledAppsError)
        tvEmpty = findViewById(R.id.tvInstalledAppsEmpty)
        listContainer = findViewById(R.id.layoutInstalledAppsList)

        btnScanAll.setOnClickListener { scanAllVisibleApps() }
        btnScanApk.setOnClickListener { launchApkPicker() }
        findViewById<AppCompatButton>(R.id.btnRetryLoadApps).setOnClickListener { loadInstalledApps() }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderApps()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        loadInstalledApps()
    }

    private fun applyLightSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
    }

    private fun loadInstalledApps() {
        layoutLoading.visibility = View.VISIBLE
        layoutError.visibility = View.GONE
        tvEmpty.visibility = View.GONE
        listContainer.removeAllViews()

        lifecycleScope.launch {
            try {
                allApps = withContext(Dispatchers.IO) {
                    installedAppScanner.loadVisibleApps()
                }
                layoutLoading.visibility = View.GONE
                renderApps()
            } catch (_: Exception) {
                layoutLoading.visibility = View.GONE
                layoutError.visibility = View.VISIBLE
            }
        }
    }

    private fun renderApps() {
        val query = etSearch.text.toString().trim().lowercase()
        val filtered = allApps.filter { app ->
            query.isEmpty() ||
                app.appName.lowercase().contains(query) ||
                app.packageName.lowercase().contains(query)
        }

        tvCount.text = getString(R.string.app_scanner_apps_count_format, filtered.size)
        listContainer.removeAllViews()

        if (filtered.isEmpty()) {
            tvEmpty.setText(
                if (allApps.isEmpty()) {
                    R.string.app_scanner_empty_apps
                } else {
                    R.string.app_scanner_empty_search
                }
            )
            tvEmpty.visibility = View.VISIBLE
            return
        }
        tvEmpty.visibility = View.GONE

        val inflater = LayoutInflater.from(this)
        filtered.forEach { app ->
            val row = inflater.inflate(R.layout.item_installed_app, listContainer, false)
            row.findViewById<TextView>(R.id.tvInstalledAppName).text = app.appName
            row.findViewById<TextView>(R.id.tvInstalledAppPackage).text = app.packageName
            row.findViewById<TextView>(R.id.tvInstalledAppVersion).text = formatVersion(
                app.versionName,
                app.versionCode
            )

            val iconView = row.findViewById<ImageView>(R.id.ivInstalledAppIcon)
            val icon = installedAppScanner.loadAppIcon(app.packageName)
            if (icon != null) {
                iconView.setImageDrawable(icon)
            } else {
                iconView.setImageResource(R.drawable.ic_app_scanner)
            }

            row.findViewById<AppCompatButton>(R.id.btnScanInstalledApp).apply {
                isEnabled = !isScanning
                setOnClickListener { scanSingleApp(app) }
            }
            listContainer.addView(row)
        }
    }

    private fun scanSingleApp(app: InstalledAppSummary) {
        if (isScanning) return
        setScanningState(true, getString(R.string.app_scanner_scanning_single, app.appName), 0, 1, indeterminate = true)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                installedAppScanner.scanPackage(app.packageName)
            }
            val saved = repository.saveResult(result)
            setScanningState(false, "", 0, 1, indeterminate = false)

            if (saved != null) {
                openResult(saved.id)
            } else {
                Toast.makeText(
                    this@AppSafetyScannerActivity,
                    R.string.app_scanner_save_error,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun scanAllVisibleApps() {
        if (isScanning) return
        if (allApps.isEmpty()) {
            Toast.makeText(this, R.string.app_scanner_empty_apps, Toast.LENGTH_SHORT).show()
            return
        }

        val snapshot = allApps.toList()
        val total = snapshot.size
        setScanningState(
            true,
            getString(R.string.app_scanner_scanning_progress, 0, total),
            0,
            total,
            indeterminate = false
        )

        lifecycleScope.launch {
            var flaggedCount = 0
            for (index in snapshot.indices) {
                val app = snapshot[index]
                val completed = index + 1
                tvProgress.text = getString(R.string.app_scanner_scanning_progress, completed, total)
                pbProgress.progress = completed

                val result = withContext(Dispatchers.IO) {
                    installedAppScanner.scanPackage(app.packageName)
                }
                if (result.riskLevel == AppRiskLevel.SUSPICIOUS ||
                    result.riskLevel == AppRiskLevel.HIGH_RISK
                ) {
                    flaggedCount++
                }
                repository.saveResult(result)
            }

            setScanningState(false, "", 0, total, indeterminate = false)
            Toast.makeText(
                this@AppSafetyScannerActivity,
                getString(R.string.app_scanner_scan_all_done, total, flaggedCount),
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(this@AppSafetyScannerActivity, AppScanHistoryActivity::class.java))
        }
    }

    private fun launchApkPicker() {
        if (isScanning) return
        try {
            apkPickerLauncher.launch(
                arrayOf(
                    "application/vnd.android.package-archive",
                    "application/octet-stream"
                )
            )
        } catch (_: Exception) {
            Toast.makeText(this, R.string.app_scanner_picker_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun scanSelectedApk(uri: Uri) {
        if (isScanning) return
        setScanningState(
            true,
            getString(R.string.app_scanner_scanning_apk),
            0,
            1,
            indeterminate = true
        )

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                apkFileScanner.scanApkUri(uri)
            }
            val saved = repository.saveResult(result)
            setScanningState(false, "", 0, 1, indeterminate = false)

            if (saved != null) {
                openResult(saved.id)
            } else {
                Toast.makeText(
                    this@AppSafetyScannerActivity,
                    R.string.app_scanner_save_error,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun setScanningState(
        scanning: Boolean,
        message: String,
        progress: Int,
        max: Int,
        indeterminate: Boolean
    ) {
        isScanning = scanning
        btnScanAll.isEnabled = !scanning
        btnScanApk.isEnabled = !scanning
        layoutProgress.visibility = if (scanning) View.VISIBLE else View.GONE
        if (scanning) {
            tvProgress.text = message
            pbProgress.isIndeterminate = indeterminate
            if (!indeterminate) {
                pbProgress.max = max.coerceAtLeast(1)
                pbProgress.progress = progress
            }
        }
        renderApps()
    }

    private fun openResult(recordId: String) {
        startActivity(
            Intent(this, AppScanResultActivity::class.java).apply {
                putExtra(EXTRA_SCAN_ID, recordId)
            }
        )
    }

    private fun formatVersion(versionName: String?, versionCode: Long?): String = when {
        !versionName.isNullOrBlank() && versionCode != null ->
            getString(R.string.app_scanner_version_full, versionName, versionCode)
        !versionName.isNullOrBlank() ->
            getString(R.string.app_scanner_version_name_only, versionName)
        versionCode != null ->
            getString(R.string.app_scanner_version_code_only, versionCode)
        else -> getString(R.string.app_scanner_version_unavailable)
    }

    companion object {
        const val EXTRA_SCAN_ID = "extra_app_scan_id"
    }
}
