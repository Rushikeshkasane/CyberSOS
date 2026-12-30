package com.example.cybersos

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class QRHistoryActivity : QrThemeActivity() {

    private val navigationGuard = QrNavigationGuard()
    private lateinit var searchField: EditText
    private lateinit var filterContainer: LinearLayout
    private lateinit var historyContainer: LinearLayout
    private lateinit var emptyState: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptyMessage: TextView
    private lateinit var historyLoading: View
    private lateinit var historyContent: View
    private lateinit var historyError: View
    private lateinit var retryButton: AppCompatButton
    private lateinit var clearAllButton: AppCompatButton

    private val filterViews = mutableMapOf<QrHistoryFilter, TextView>()
    private var activeFilter = QrHistoryFilter.ALL
    private var entries: List<QrHistoryEntry> = emptyList()
    private var isLoading = true
    private var hasLoadError = false
    private lateinit var repository: QrScanHistoryRepository
    private val historyObserver = QrHistoryObserver(::onHistoryStateChanged)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_history)
        QrBottomNavigation.bind(this, QrBottomTab.HISTORY, navigationGuard)

        repository = QrScanHistoryRepository.getInstance(applicationContext)
        searchField = findViewById(R.id.etQrHistorySearch)
        filterContainer = findViewById(R.id.qrHistoryFilters)
        historyContainer = findViewById(R.id.qrHistoryList)
        emptyState = findViewById(R.id.qrHistoryEmptyState)
        emptyTitle = findViewById(R.id.tvQrHistoryEmptyTitle)
        emptyMessage = findViewById(R.id.tvQrHistoryEmptyMessage)
        historyLoading = findViewById(R.id.qrHistoryLoadingState)
        historyContent = findViewById(R.id.qrHistoryContent)
        historyError = findViewById(R.id.tvQrHistoryError)
        retryButton = findViewById(R.id.btnQrHistoryRetry)
        clearAllButton = findViewById(R.id.btnQrHistoryClearAll)

        findViewById<ImageButton>(R.id.btnQrHistoryBack).setOnClickListener { finish() }
        retryButton.setOnClickListener { repository.refresh() }
        clearAllButton.setOnClickListener { confirmClearAll() }
        searchField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_DONE) {
                false
            } else {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(searchField.windowToken, 0)
                searchField.clearFocus()
                true
            }
        }
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) =
                Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderHistory()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        createFilterChips()
        renderHistory()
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
            QrHistoryFilter.ALL to R.string.qr_history_filter_all,
            QrHistoryFilter.LOW to R.string.qr_history_filter_low,
            QrHistoryFilter.MEDIUM to R.string.qr_history_filter_medium,
            QrHistoryFilter.HIGH to R.string.qr_history_filter_high
        )
        filters.forEach { (filter, labelResource) ->
            val chip = TextView(this).apply {
                gravity = Gravity.CENTER
                text = getString(labelResource)
                textSize = 12f
                setPadding(dp(8), dp(9), dp(8), dp(9))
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
            val accent = getColor(R.color.qr_primary)
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(getColor(if (isSelected) R.color.qr_primary else R.color.qr_primary_soft))
                setStroke(dp(1), if (isSelected) accent else getColor(R.color.qr_border))
            }
            chip.setTextColor(
                getColor(if (isSelected) R.color.qr_surface else R.color.qr_text_secondary)
            )
        }
    }

    private fun renderHistory() {
        val filteredEntries = filterQrHistory(
            entries = entries,
            query = searchField.text.toString(),
            filter = activeFilter
        )
        historyContainer.removeAllViews()
        clearAllButton.visibility =
            if (entries.isNotEmpty() && !isLoading) View.VISIBLE else View.GONE

        if (isLoading) {
            emptyState.visibility = View.GONE
            return
        }

        if (filteredEntries.isEmpty()) {
            emptyState.visibility = if (hasLoadError) View.GONE else View.VISIBLE
            val hasAnyEntries = entries.isNotEmpty()
            emptyTitle.setText(
                if (hasAnyEntries) R.string.qr_history_no_match_title
                else R.string.qr_history_empty_title
            )
            emptyMessage.setText(
                if (hasAnyEntries) R.string.qr_history_no_matches
                else R.string.qr_history_empty_message
            )
            return
        }

        emptyState.visibility = View.GONE
        filteredEntries.forEach { entry ->
            historyContainer.addView(createHistoryItem(entry))
        }
    }

    private fun onHistoryStateChanged(state: QrHistoryState) {
        entries = state.entries
        isLoading = state.isLoading
        hasLoadError = state.hasError
        historyLoading.visibility = if (isLoading) View.VISIBLE else View.GONE
        historyContent.visibility = if (isLoading) View.GONE else View.VISIBLE
        historyError.visibility = if (hasLoadError) View.VISIBLE else View.GONE
        retryButton.visibility = if (hasLoadError) View.VISIBLE else View.GONE
        renderHistory()
    }

    private fun createHistoryItem(entry: QrHistoryEntry): View {
        val item = LayoutInflater.from(this)
            .inflate(R.layout.item_qr_history, historyContainer, false)
        val analysis = entry.analysis
        val riskColors = riskColors(analysis.riskAssessment.level)
        val title = when (analysis.payloadType) {
            QrContentType.URL -> analysis.extractedDomain
                ?: analysis.originalPayload.lineSequence().firstOrNull().orEmpty()
            QrContentType.UPI -> analysis.upiDetails?.payeeAddress
                ?: analysis.originalPayload.lineSequence().firstOrNull().orEmpty()
            QrContentType.TEXT, QrContentType.OTHER ->
                analysis.originalPayload.lineSequence().firstOrNull().orEmpty()
        }

        item.findViewById<TextView>(R.id.tvQrHistoryItemTitle).text = title
        item.findViewById<TextView>(R.id.tvQrHistoryItemPayload).apply {
            text = analysis.originalPayload
            visibility = if (title == analysis.originalPayload.lineSequence().firstOrNull()) {
                View.GONE
            } else {
                View.VISIBLE
            }
        }
        item.findViewById<TextView>(R.id.tvQrHistoryItemType).text =
            analysis.payloadType.name
        item.findViewById<TextView>(R.id.tvQrHistoryItemScore).apply {
            text = getString(
                R.string.qr_history_score_format,
                analysis.riskAssessment.level.name,
                analysis.riskAssessment.score
            )
            setTextColor(getColor(riskColors.first))
            backgroundTintList = ColorStateList.valueOf(getColor(riskColors.second))
        }
        item.findViewById<TextView>(R.id.tvQrHistoryItemDate).text =
            historyDateFormat.format(Date(entry.scannedAtMillis))

        item.findViewById<AppCompatButton>(R.id.btnQrHistoryViewDetails).setOnClickListener {
            navigationGuard.navigate(
                this,
                Intent(this, QRDetailsActivity::class.java).apply {
                    putExtra(EXTRA_QR_CONTENT, analysis.originalPayload)
                    putExtra(EXTRA_QR_TYPE, analysis.payloadType.name)
                    putExtra(EXTRA_QR_ANALYSIS, analysis.toBundle())
                    putExtra(EXTRA_QR_IS_SAMPLE, false)
                    putExtra(EXTRA_QR_SCANNED_AT, entry.scannedAtMillis)
                }
            )
        }
        item.findViewById<ImageButton>(R.id.btnQrHistoryDelete).setOnClickListener {
            confirmDelete(entry)
        }
        return item
    }

    private fun confirmDelete(entry: QrHistoryEntry) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.qr_history_delete_title)
            .setMessage(R.string.qr_history_delete_message)
            .setNegativeButton(R.string.qr_history_delete_cancel, null)
            .setPositiveButton(R.string.qr_history_delete_confirm) { _, _ ->
                repository.delete(entry.id)
            }
            .show()
            .applyQrColors(this, R.color.qr_danger)
    }

    private fun confirmClearAll() {
        if (entries.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.qr_history_clear_all_title)
            .setMessage(R.string.qr_history_clear_all_message)
            .setNegativeButton(R.string.qr_history_delete_cancel, null)
            .setPositiveButton(R.string.qr_history_clear_all_confirm) { _, _ ->
                repository.clearAll()
            }
            .show()
            .applyQrColors(this, R.color.qr_danger)
    }

    private fun riskColors(level: QrRiskLevel): Pair<Int, Int> = when (level) {
        QrRiskLevel.LOW -> R.color.qr_safe to R.color.qr_safe_soft
        QrRiskLevel.MEDIUM -> R.color.qr_warning to R.color.qr_warning_soft
        QrRiskLevel.HIGH -> R.color.qr_danger to R.color.qr_danger_soft
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        val historyDateFormat = SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault())
    }
}
