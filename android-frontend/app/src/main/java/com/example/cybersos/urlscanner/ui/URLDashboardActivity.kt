package com.example.cybersos.urlscanner.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import com.example.cybersos.urlscanner.model.UrlHistoryEntry
import com.example.cybersos.urlscanner.model.UrlRiskLevel
import com.example.cybersos.urlscanner.model.toBundle
import com.example.cybersos.urlscanner.repository.UrlHistoryObserver
import com.example.cybersos.urlscanner.repository.UrlHistoryState
import com.example.cybersos.urlscanner.repository.UrlScanHistoryRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class URLDashboardActivity : QrThemeActivity() {

    private val navigationGuard = UrlNavigationGuard()
    private lateinit var repository: UrlScanHistoryRepository

    private lateinit var etUrlInput: EditText
    private lateinit var btnClearUrl: ImageButton
    private lateinit var btnPasteUrl: AppCompatButton
    private lateinit var btnScanUrl: AppCompatButton
    private lateinit var tvUrlError: TextView
    private lateinit var btnSettings: ImageButton

    private lateinit var recentContainer: LinearLayout
    private lateinit var tvRecentEmpty: TextView
    private lateinit var tvViewAll: TextView

    private val historyObserver = UrlHistoryObserver(::onHistoryStateChanged)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_url_dashboard)
        UrlBottomNavigation.bind(this, UrlBottomTab.HOME, navigationGuard)

        repository = UrlScanHistoryRepository.getInstance(applicationContext)

        etUrlInput = findViewById(R.id.etUrlDashboardInput)
        btnClearUrl = findViewById(R.id.btnUrlDashboardClear)
        btnPasteUrl = findViewById(R.id.btnUrlDashboardPaste)
        btnScanUrl = findViewById(R.id.btnUrlDashboardScan)
        tvUrlError = findViewById(R.id.tvUrlDashboardError)
        btnSettings = findViewById(R.id.btnUrlDashboardSettings)

        recentContainer = findViewById(R.id.urlDashboardRecentContainer)
        tvRecentEmpty = findViewById(R.id.tvUrlDashboardRecentEmpty)
        tvViewAll = findViewById(R.id.tvUrlDashboardViewAll)

        setupListeners()
        updateInputState()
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
        updateInputState()
        if (::repository.isInitialized) repository.refresh()
    }

    private fun setupListeners() {
        btnSettings.setOnClickListener {
            navigationGuard.navigate(this, Intent(this, URLSettingsActivity::class.java))
        }

        btnClearUrl.setOnClickListener {
            etUrlInput.text.clear()
            tvUrlError.visibility = View.GONE
            updateInputState()
        }

        btnPasteUrl.setOnClickListener {
            pasteFromClipboard()
        }

        btnScanUrl.setOnClickListener {
            startScan()
        }

        tvViewAll.setOnClickListener {
            navigationGuard.navigate(this, Intent(this, URLHistoryActivity::class.java))
        }

        etUrlInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                tvUrlError.visibility = View.GONE
                updateInputState()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        etUrlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                if (btnScanUrl.isEnabled) {
                    startScan()
                }
                true
            } else {
                false
            }
        }
    }

    private fun pasteFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = clipboard?.primaryClip
        if (clip != null && clip.itemCount > 0) {
            val pasteText = clip.getItemAt(0).text?.toString()?.trim().orEmpty()
            if (pasteText.isNotEmpty()) {
                etUrlInput.setText(pasteText)
                etUrlInput.setSelection(etUrlInput.text.length)
            }
        }
    }

    private fun updateInputState() {
        val text = etUrlInput.text.toString().trim()
        val hasText = text.isNotEmpty()
        btnClearUrl.visibility = if (hasText) View.VISIBLE else View.GONE
        btnScanUrl.isEnabled = hasText
    }

    private fun startScan() {
        val rawUrl = etUrlInput.text.toString().trim()
        if (rawUrl.isEmpty()) {
            showError(getString(R.string.url_error_empty))
            return
        }

        val normalizedUrl = prepareUrl(rawUrl)
        if (!isValidUrlStructure(normalizedUrl)) {
            showError(getString(R.string.url_error_invalid))
            return
        }

        tvUrlError.visibility = View.GONE
        hideKeyboard()

        val intent = Intent(this, URLScanActivity::class.java).apply {
            putExtra(EXTRA_URL_INPUT, normalizedUrl)
        }
        if (navigationGuard.navigate(this, intent)) {
            btnScanUrl.isEnabled = false
        }
    }

    private fun showError(message: String) {
        tvUrlError.text = message
        tvUrlError.visibility = View.VISIBLE
    }

    private fun prepareUrl(input: String): String {
        val trimmed = input.trim()
        return if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            "https://$trimmed"
        } else {
            trimmed
        }
    }

    private fun isValidUrlStructure(url: String): Boolean {
        if (url.length < 4) return false
        val uri = try {
            java.net.URI(url)
        } catch (_: Exception) {
            return false
        }
        val host = uri.host ?: return false
        return host.contains('.') && host.length >= 3 && !host.startsWith(".") && !host.endsWith(".")
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etUrlInput.windowToken, 0)
        etUrlInput.clearFocus()
    }

    private fun onHistoryStateChanged(state: UrlHistoryState) {
        recentContainer.removeAllViews()
        val hasEntries = state.entries.isNotEmpty()
        tvRecentEmpty.visibility = if (hasEntries) View.GONE else View.VISIBLE
        if (!hasEntries && state.hasError) {
            tvRecentEmpty.text = getString(R.string.url_dashboard_history_error)
        } else if (!hasEntries) {
            tvRecentEmpty.text = getString(R.string.url_recent_scans_empty)
        }
        recentContainer.visibility = if (hasEntries) View.VISIBLE else View.GONE

        state.entries.take(3).forEach { entry ->
            recentContainer.addView(createRecentItem(entry))
        }
    }

    private fun createRecentItem(entry: UrlHistoryEntry): View {
        val item = LayoutInflater.from(this)
            .inflate(R.layout.item_url_recent_scan, recentContainer, false)
        val analysis = entry.analysis
        val domain = analysis.domain.ifBlank { analysis.originalUrl }
        val risk = analysis.riskAssessment

        item.findViewById<TextView>(R.id.tvRecentUrlTitle).text = domain
        item.findViewById<TextView>(R.id.tvRecentMeta).text =
            recentDateFormat.format(Date(entry.scannedAtMillis))

        val icon = item.findViewById<ImageView>(R.id.ivRecentStatusIcon)
        val badge = item.findViewById<TextView>(R.id.tvRecentBadge)

        when (risk.level) {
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

        item.setOnClickListener {
            val intent = Intent(this, URLDetailsActivity::class.java).apply {
                putExtra(EXTRA_URL_ANALYSIS, analysis.toBundle())
                putExtra(EXTRA_URL_SCANNED_AT, entry.scannedAtMillis)
            }
            navigationGuard.navigate(this, intent)
        }
        return item
    }

    companion object {
        const val EXTRA_URL_INPUT = "extra_url_input"
        const val EXTRA_URL_ANALYSIS = "extra_url_analysis"
        const val EXTRA_URL_SCANNED_AT = "extra_url_scanned_at"
        private val recentDateFormat get() = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
    }
}
