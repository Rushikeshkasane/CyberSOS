package com.example.cybersos.appscanner

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AppScanHistoryActivity : AppCompatActivity() {

    private lateinit var repository: AppScanRepository
    private lateinit var etSearch: EditText
    private lateinit var filterContainer: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var layoutLoading: View
    private lateinit var layoutError: View
    private lateinit var tvEmpty: TextView
    private lateinit var btnClearAll: AppCompatButton

    private val filterViews = mutableMapOf<AppRiskLevel?, TextView>()
    private var activeFilter: AppRiskLevel? = null
    private var allRecords: List<AppScanEntity> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_NO
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_scan_history)
        applyLightSystemBars()

        repository = AppScanRepository.getInstance(applicationContext)

        findViewById<ImageButton>(R.id.btnAppHistoryBack).setOnClickListener { finish() }
        etSearch = findViewById(R.id.etAppHistorySearch)
        filterContainer = findViewById(R.id.appHistoryFilterContainer)
        listContainer = findViewById(R.id.layoutAppHistoryList)
        layoutLoading = findViewById(R.id.layoutAppHistoryLoading)
        layoutError = findViewById(R.id.layoutAppHistoryError)
        tvEmpty = findViewById(R.id.tvAppHistoryEmpty)
        btnClearAll = findViewById(R.id.btnAppHistoryClearAll)

        btnClearAll.setOnClickListener { confirmClearAll() }
        findViewById<AppCompatButton>(R.id.btnAppHistoryRetry).setOnClickListener { loadHistory() }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderFilteredList()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        createFilterChips()
    }

    override fun onResume() {
        super.onResume()
        loadHistory()
    }

    private fun applyLightSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
    }

    private fun createFilterChips() {
        val filters = listOf(
            null to R.string.browser_monitor_filter_all,
            AppRiskLevel.SAFE to R.string.browser_monitor_filter_safe,
            AppRiskLevel.SUSPICIOUS to R.string.browser_monitor_filter_suspicious,
            AppRiskLevel.HIGH_RISK to R.string.browser_monitor_filter_high_risk,
            AppRiskLevel.UNKNOWN to R.string.browser_monitor_filter_unknown
        )
        filters.forEach { (level, labelRes) ->
            val chip = TextView(this).apply {
                gravity = Gravity.CENTER
                text = getString(labelRes)
                textSize = 12f
                setPadding(dp(14), dp(8), dp(14), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    activeFilter = level
                    updateChipStyles()
                    renderFilteredList()
                }
            }
            filterViews[level] = chip
            filterContainer.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(38)
                ).apply { marginEnd = dp(8) }
            )
        }
        updateChipStyles()
    }

    private fun updateChipStyles() {
        filterViews.forEach { (level, chip) ->
            val selected = level == activeFilter
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(getColor(if (selected) R.color.bm_accent else R.color.bm_surface_alt))
                setStroke(
                    dp(1),
                    getColor(if (selected) R.color.bm_accent else R.color.bm_border)
                )
            }
            chip.setTextColor(
                getColor(if (selected) R.color.white else R.color.bm_text_primary)
            )
        }
    }

    private fun loadHistory() {
        layoutLoading.visibility = View.VISIBLE
        layoutError.visibility = View.GONE
        tvEmpty.visibility = View.GONE
        listContainer.removeAllViews()

        lifecycleScope.launch {
            try {
                allRecords = repository.getAll()
                layoutLoading.visibility = View.GONE
                btnClearAll.visibility = if (allRecords.isNotEmpty()) View.VISIBLE else View.GONE
                renderFilteredList()
            } catch (_: Exception) {
                layoutLoading.visibility = View.GONE
                layoutError.visibility = View.VISIBLE
                btnClearAll.visibility = View.GONE
            }
        }
    }

    private fun renderFilteredList() {
        val query = etSearch.text.toString().trim().lowercase(Locale.ROOT)
        val filtered = allRecords.filter { entity ->
            val matchesFilter = activeFilter == null || entity.riskLevel == activeFilter?.name
            val matchesQuery = query.isEmpty() ||
                entity.appName.lowercase(Locale.ROOT).contains(query) ||
                entity.packageName.lowercase(Locale.ROOT).contains(query) ||
                entity.riskLevel.lowercase(Locale.ROOT).contains(query)
            matchesFilter && matchesQuery
        }

        listContainer.removeAllViews()
        if (filtered.isEmpty()) {
            tvEmpty.setText(
                if (allRecords.isEmpty()) {
                    R.string.app_scanner_history_empty
                } else {
                    R.string.app_scanner_history_empty_filtered
                }
            )
            tvEmpty.visibility = View.VISIBLE
            return
        }
        tvEmpty.visibility = View.GONE

        val inflater = LayoutInflater.from(this)
        filtered.forEach { entity ->
            val result = entity.toScanResult()
            val item = inflater.inflate(R.layout.item_app_scan_history, listContainer, false)

            item.findViewById<TextView>(R.id.tvAppHistoryName).text = result.appName
            item.findViewById<TextView>(R.id.tvAppHistoryPackage).text = result.packageName

            val dateStr = DATE_FORMAT.format(Date(result.scannedAtMillis))
            val versionStr = result.versionName?.takeIf { it.isNotBlank() }?.let { "v$it" }
                ?: getString(R.string.app_scanner_version_short_na)
            val statusNote = if (result.analysisStatus != AppAnalysisStatus.COMPLETE) {
                " • ${result.analysisStatus.displayLabel}"
            } else {
                ""
            }
            item.findViewById<TextView>(R.id.tvAppHistoryMeta).text =
                getString(
                    R.string.app_scanner_history_meta_format,
                    versionStr,
                    result.scanType.displayLabel,
                    dateStr,
                    statusNote
                )

            val (iconRes, fgRes, bgRes) = when (result.riskLevel) {
                AppRiskLevel.HIGH_RISK ->
                    Triple(R.drawable.ic_shield_warning, R.color.bm_high_risk, R.color.bm_high_risk_bg)
                AppRiskLevel.SUSPICIOUS ->
                    Triple(R.drawable.ic_shield_warning, R.color.bm_suspicious, R.color.bm_suspicious_bg)
                AppRiskLevel.SAFE ->
                    Triple(R.drawable.ic_shield_check, R.color.bm_safe, R.color.bm_safe_bg)
                AppRiskLevel.UNKNOWN ->
                    Triple(R.drawable.ic_shield_unknown, R.color.bm_unknown, R.color.bm_unknown_bg)
            }
            val fg = getColor(fgRes)
            val bg = getColor(bgRes)
            item.findViewById<View>(R.id.layoutAppHistoryIconWrap).background =
                GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(bg)
                }
            item.findViewById<ImageView>(R.id.ivAppHistoryIcon).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(fg)
            }
            item.findViewById<TextView>(R.id.tvAppHistoryRiskBadge).apply {
                text = result.riskLevel.displayLabel.uppercase(Locale.ROOT)
                setTextColor(fg)
                backgroundTintList = ColorStateList.valueOf(bg)
            }

            item.setOnClickListener {
                startActivity(
                    Intent(this, AppScanResultActivity::class.java).apply {
                        putExtra(AppSafetyScannerActivity.EXTRA_SCAN_ID, entity.id)
                    }
                )
            }
            listContainer.addView(item)
        }
    }

    private fun confirmClearAll() {
        if (allRecords.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.app_scanner_clear_title)
            .setMessage(R.string.app_scanner_clear_message)
            .setNegativeButton(R.string.url_history_clear_cancel, null)
            .setPositiveButton(R.string.app_scanner_clear_confirm) { _, _ ->
                lifecycleScope.launch {
                    repository.clearAll()
                    loadHistory()
                }
            }
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        val DATE_FORMAT get() = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
    }
}
