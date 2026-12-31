package com.example.cybersos.urlscanner.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R

class URLDashboardActivity : QrThemeActivity() {

    private val navigationGuard = UrlNavigationGuard()

    private lateinit var etUrlInput: EditText
    private lateinit var btnClearUrl: ImageButton
    private lateinit var btnPasteUrl: AppCompatButton
    private lateinit var btnScanUrl: AppCompatButton
    private lateinit var tvUrlError: TextView
    private lateinit var btnSettings: ImageButton
    private lateinit var btnBack: ImageButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_url_dashboard)
        UrlBottomNavigation.bind(this, UrlBottomTab.HOME, navigationGuard)

        etUrlInput = findViewById(R.id.etUrlDashboardInput)
        btnClearUrl = findViewById(R.id.btnUrlDashboardClear)
        btnPasteUrl = findViewById(R.id.btnUrlDashboardPaste)
        btnScanUrl = findViewById(R.id.btnUrlDashboardScan)
        tvUrlError = findViewById(R.id.tvUrlDashboardError)
        btnSettings = findViewById(R.id.btnUrlDashboardSettings)
        btnBack = findViewById(R.id.btnUrlDashboardBack)

        btnBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        setupListeners()
        updateInputState()
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
        updateInputState()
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

    companion object {
        const val EXTRA_URL_INPUT = "extra_url_input"
        const val EXTRA_URL_ANALYSIS = "extra_url_analysis"
        const val EXTRA_URL_SCANNED_AT = "extra_url_scanned_at"
    }
}
