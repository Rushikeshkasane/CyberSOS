package com.example.cybersos.urlscanner.ui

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
import android.widget.Toast
import androidx.appcompat.widget.AppCompatButton
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import com.example.cybersos.urlscanner.model.UrlHistoryEntry
import com.example.cybersos.urlscanner.model.UrlHistoryFilter
import com.example.cybersos.urlscanner.model.UrlRiskLevel
import com.example.cybersos.urlscanner.model.toBundle
import com.example.cybersos.urlscanner.repository.UrlHistoryObserver
import com.example.cybersos.urlscanner.repository.UrlHistoryState
import com.example.cybersos.urlscanner.repository.UrlScanHistoryRepository
import com.example.cybersos.urlscanner.repository.filterUrlHistory
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class URLHistoryActivity : QrThemeActivity() {

    private val navigationGuard = UrlNavigationGuard()
    private lateinit var repository: UrlScanHistoryRepository

    private lateinit var etSearch: EditText
    private lateinit var filterContainer: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var tvEmpty: TextView
    private lateinit var btnClearAll: AppCompatButton
    private lateinit var btnRetry: AppCompatButton
    private lateinit var btnBack: ImageButton

    private val filterViews = mutableMapOf<UrlHistoryFilter, TextView>()
    private var activeFilter = UrlHistoryFilter.ALL
    private var allEntries: List<UrlHistoryEntry> = emptyList()
    private var historyState = UrlHistoryState()

    private val historyObserver = UrlHistoryObserver(::onHistoryStateChanged)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_url_history)
        UrlBottomNavigation.bind(this, UrlBottomTab.HISTORY, navigationGuard)

        repository = UrlScanHistoryRepository.getInstance(applicationContext)

        btnBack = findViewById(R.id.btnUrlHistoryBack)
        etSearch = findViewById(R.id.etUrlHistorySearch)
        filterContainer = findViewById(R.id.urlHistoryFilterContainer)
        listContainer = findViewById(R.id.urlHistoryListContainer)
        tvEmpty = findViewById(R.id.tvUrlHistoryEmpty)
        btnClearAll = findViewById(R.id.btnUrlHistoryClearAll)
        btnRetry = findViewById(R.id.btnUrlHistoryRetry)

        btnBack.setOnClickListener { finish() }
        btnClearAll.setOnClickListener { confirmClearAll() }
        btnRetry.setOnClickListener { repository.refresh() }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderHistory()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        createFilterChips()
    }

    override fun onStart() {
        super.onStart()
        repository.addObserver(historyObserver)
    }

    override fun onStop() {
        repository.removeObserver(historyObserver)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
        if (::repository.isInitialized) repository.refresh()
    }

    private fun createFilterChips() {
        val filters = listOf(
            UrlHistoryFilter.ALL to R.string.url_history_filter_all,
            UrlHistoryFilter.LOW to R.string.url_history_filter_low,
            UrlHistoryFilter.MEDIUM to R.string.url_history_filter_medium,
            UrlHistoryFilter.HIGH to R.string.url_history_filter_high,
            UrlHistoryFilter.UNKNOWN to R.string.url_history_filter_unavailable
        )
        filters.forEach { (filter, labelRes) ->
            val chip = TextView(this).apply {
                gravity = Gravity.CENTER
                text = getString(labelRes)
                textSize = 12f
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    activeFilter = filter
                    updateFilterChipStyles()
                    renderHistory()
                }
            }
            filterViews[filter] = chip
            filterContainer.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(48)
                ).apply {
                    marginEnd = dp(8)
                }
            )
        }
        updateFilterChipStyles()
    }

    private fun updateFilterChipStyles() {
        filterViews.forEach { (filter, chip) ->
            val isSelected = filter == activeFilter
            val accent = getColor(R.color.url_primary)
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(getColor(if (isSelected) R.color.url_primary else R.color.url_card_bg))
                setStroke(dp(1), if (isSelected) accent else getColor(R.color.url_border))
            }
            chip.setTextColor(
                getColor(if (isSelected) R.color.white else R.color.url_text_secondary)
            )
        }
    }

    private fun onHistoryStateChanged(state: UrlHistoryState) {
        historyState = state
        allEntries = state.entries
        btnClearAll.visibility = if (allEntries.isNotEmpty()) View.VISIBLE else View.GONE
        renderHistory()
    }

    private fun renderHistory() {
        val filtered = filterUrlHistory(
            entries = allEntries,
            query = etSearch.text.toString(),
            filter = activeFilter
        )

        listContainer.removeAllViews()
        val hasItems = filtered.isNotEmpty()
        tvEmpty.visibility = if (hasItems) View.GONE else View.VISIBLE
        listContainer.visibility = if (hasItems) View.VISIBLE else View.GONE
        btnRetry.visibility = if (!hasItems && historyState.hasError) View.VISIBLE else View.GONE
        if (!hasItems) {
            tvEmpty.text = when {
                historyState.hasError -> getString(R.string.url_history_load_error)
                historyState.isLoading -> getString(R.string.url_history_loading)
                allEntries.isEmpty() -> getString(R.string.url_recent_scans_empty)
                else -> getString(R.string.url_history_no_matching)
            }
        }

        filtered.forEach { entry ->
            listContainer.addView(createHistoryItemView(entry))
        }
    }

    private fun createHistoryItemView(entry: UrlHistoryEntry): View {
        val item = LayoutInflater.from(this)
            .inflate(R.layout.item_url_recent_scan, listContainer, false)
        val analysis = entry.analysis
        val domain = analysis.domain.ifBlank { analysis.originalUrl }
        val risk = analysis.riskAssessment

        item.findViewById<TextView>(R.id.tvRecentUrlTitle).text = domain
        item.findViewById<TextView>(R.id.tvRecentMeta).text =
            historyDateFormat.format(Date(entry.scannedAtMillis))

        val icon = item.findViewById<ImageView>(R.id.ivRecentStatusIcon)
        val badge = item.findViewById<TextView>(R.id.tvRecentBadge)

        when (analysis.backendPrediction) {
            "phishing" -> {
                icon.setImageResource(R.drawable.ic_shield_warning)
                icon.imageTintList = ColorStateList.valueOf(getColor(R.color.url_danger))
                badge.text = getString(R.string.url_result_phishing_label)
                badge.setTextColor(getColor(R.color.url_danger))
                badge.backgroundTintList = ColorStateList.valueOf(getColor(R.color.url_danger_bg))
            }
            "legitimate" -> {
                icon.setImageResource(R.drawable.ic_shield_check)
                icon.imageTintList = ColorStateList.valueOf(getColor(R.color.url_safe))
                badge.text = getString(R.string.url_result_legitimate_label)
                badge.setTextColor(getColor(R.color.url_safe))
                badge.backgroundTintList = ColorStateList.valueOf(getColor(R.color.url_safe_bg))
            }
            null -> when (risk.level) {
                UrlRiskLevel.HIGH -> {
                    icon.setImageResource(R.drawable.ic_shield_warning)
                    icon.imageTintList = ColorStateList.valueOf(getColor(R.color.url_danger))
                    badge.text = getString(R.string.url_result_high_risk_label)
                    badge.setTextColor(getColor(R.color.url_danger))
                    badge.backgroundTintList = ColorStateList.valueOf(getColor(R.color.url_danger_bg))
                }
                UrlRiskLevel.LOW -> {
                    icon.setImageResource(R.drawable.ic_shield_check)
                    icon.imageTintList = ColorStateList.valueOf(getColor(R.color.url_safe))
                    badge.text = getString(R.string.url_result_low_risk_label)
                    badge.setTextColor(getColor(R.color.url_safe))
                    badge.backgroundTintList = ColorStateList.valueOf(getColor(R.color.url_safe_bg))
                }
                UrlRiskLevel.MEDIUM -> {
                    icon.setImageResource(R.drawable.ic_shield_warning)
                    icon.imageTintList = ColorStateList.valueOf(getColor(R.color.url_warning))
                    badge.text = getString(R.string.url_result_medium_risk_label)
                    badge.setTextColor(getColor(R.color.url_warning))
                    badge.backgroundTintList = ColorStateList.valueOf(getColor(R.color.url_warning_bg))
                }
                else -> {
                    icon.setImageResource(R.drawable.ic_shield_unknown)
                    icon.imageTintList = ColorStateList.valueOf(getColor(R.color.url_warning))
                    badge.text = getString(R.string.url_result_unknown_label)
                    badge.setTextColor(getColor(R.color.url_warning))
                    badge.backgroundTintList = ColorStateList.valueOf(getColor(R.color.url_warning_bg))
                }
            }
            else -> {
                icon.setImageResource(R.drawable.ic_shield_unknown)
                icon.imageTintList = ColorStateList.valueOf(getColor(R.color.url_warning))
                badge.text = analysis.backendPrediction.uppercase(Locale.ROOT)
                badge.setTextColor(getColor(R.color.url_warning))
                badge.backgroundTintList = ColorStateList.valueOf(getColor(R.color.url_warning_bg))
            }
        }

        item.setOnClickListener {
            val intent = Intent(this, URLDetailsActivity::class.java).apply {
                putExtra(URLDashboardActivity.EXTRA_URL_ANALYSIS, analysis.toBundle())
                putExtra(URLDashboardActivity.EXTRA_URL_SCANNED_AT, entry.scannedAtMillis)
            }
            navigationGuard.navigate(this, intent)
        }
        return item
    }

    private fun confirmClearAll() {
        if (allEntries.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.url_history_clear_all_title)
            .setMessage(R.string.url_history_clear_all_message)
            .setNegativeButton(R.string.url_history_clear_cancel, null)
            .setPositiveButton(R.string.url_history_clear_confirm) { _, _ ->
                repository.clearAll(onError = {
                    Toast.makeText(this, R.string.url_history_clear_error, Toast.LENGTH_SHORT).show()
                })
            }
            .show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        val historyDateFormat get() = SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault())
    }
}
