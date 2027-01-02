package com.example.cybersos.urlscanner.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.AppCompatButton
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import com.example.cybersos.urlscanner.model.UrlAnalysisResult
import com.example.cybersos.urlscanner.model.UrlRiskLevel
import com.example.cybersos.urlscanner.model.toUrlAnalysisResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class URLDetailsActivity : QrThemeActivity() {

    private val navigationGuard = UrlNavigationGuard()

    private lateinit var btnBack: ImageButton
    private lateinit var tvUrlText: TextView
    private lateinit var tvRiskStatus: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvDomainInfo: TextView
    private lateinit var indicatorsContainer: LinearLayout
    private lateinit var recommendationsContainer: LinearLayout
    private lateinit var btnCopy: AppCompatButton
    private lateinit var btnScanNew: AppCompatButton

    private var analysisResult: UrlAnalysisResult? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_url_details)

        btnBack = findViewById(R.id.btnUrlDetailsBack)
        tvUrlText = findViewById(R.id.tvUrlDetailsUrlText)
        tvRiskStatus = findViewById(R.id.tvUrlDetailsRiskStatus)
        tvDate = findViewById(R.id.tvUrlDetailsDate)
        tvDomainInfo = findViewById(R.id.tvUrlDetailsDomainInfo)
        indicatorsContainer = findViewById(R.id.urlDetailsIndicatorsContainer)
        recommendationsContainer = findViewById(R.id.urlDetailsRecommendationsContainer)
        btnCopy = findViewById(R.id.btnUrlDetailsCopy)
        btnScanNew = findViewById(R.id.btnUrlDetailsScanNew)

        val bundle = intent.getBundleExtra(URLDashboardActivity.EXTRA_URL_ANALYSIS)
        val scannedAt = intent.getLongExtra(URLDashboardActivity.EXTRA_URL_SCANNED_AT, System.currentTimeMillis())

        if (bundle != null) {
            analysisResult = bundle.toUrlAnalysisResult()
        }

        btnBack.setOnClickListener { finish() }

        btnCopy.setOnClickListener {
            val text = analysisResult?.originalUrl.orEmpty()
            if (text.isNotEmpty()) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = android.content.ClipData.newPlainText("URL", text)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this, R.string.url_details_copy_success, Toast.LENGTH_SHORT).show()
            }
        }

        btnScanNew.setOnClickListener {
            val intent = Intent(this, URLDashboardActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            navigationGuard.navigate(this, intent)
            finish()
        }

        renderDetails(scannedAt)
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
    }

    private fun renderDetails(scannedAt: Long) {
        val analysis = analysisResult ?: return

        tvUrlText.text = analysis.originalUrl
        tvDate.text = getString(R.string.url_scan_date_format, dateFormat.format(Date(scannedAt)))

        val yes = getString(R.string.url_details_value_yes)
        val no = getString(R.string.url_details_value_no)
        val unavailable = getString(R.string.url_details_value_unavailable)
        tvDomainInfo.text = if (analysis.backendPrediction != null) {
            getString(
                R.string.url_result_backend_domain_info_format,
                analysis.domain.ifBlank { unavailable },
                analysis.hostname.ifBlank { unavailable },
                analysis.scheme ?: unavailable
            )
        } else {
            getString(
                R.string.url_details_domain_info_format,
                analysis.domain.ifBlank { unavailable },
                analysis.hostname.ifBlank { unavailable },
                analysis.scheme ?: unavailable,
                if (analysis.usesIpAddress) yes else no,
                if (analysis.isKnownShortener) yes else no,
                if (analysis.isPhishingPattern) yes else no,
                if (analysis.isFakeGovernmentOrBank) yes else no
            )
        }

        val risk = analysis.riskAssessment
        val riskState = when {
            risk.isLimited || risk.level == UrlRiskLevel.UNKNOWN -> UrlRiskLevel.UNKNOWN
            risk.level == UrlRiskLevel.HIGH || risk.score >= 60 -> UrlRiskLevel.HIGH
            risk.level == UrlRiskLevel.MEDIUM || risk.score >= 30 -> UrlRiskLevel.MEDIUM
            else -> UrlRiskLevel.LOW
        }
        val prediction = analysis.backendPrediction
        if (prediction != null) {
            tvRiskStatus.text = getString(
                R.string.url_result_prediction_format,
                prediction.uppercase(Locale.ROOT)
            )
            tvRiskStatus.setTextColor(
                getColor(if (prediction == "phishing") R.color.url_danger else R.color.url_safe)
            )
        } else {
            val (label, color) = when (riskState) {
                UrlRiskLevel.HIGH -> R.string.url_result_high_risk_label to R.color.url_danger
                UrlRiskLevel.MEDIUM -> R.string.url_result_medium_risk_label to R.color.url_warning
                UrlRiskLevel.LOW -> R.string.url_result_low_risk_label to R.color.url_safe
                UrlRiskLevel.UNKNOWN -> R.string.url_result_unknown_label to R.color.url_warning
            }
            tvRiskStatus.text = getString(label)
            tvRiskStatus.setTextColor(getColor(color))
        }

        indicatorsContainer.removeAllViews()
        val indicators = analysis.indicators.ifEmpty {
            listOf(getString(R.string.url_details_no_indicators))
        }
        indicators.forEach { ind ->
            val tv = TextView(this).apply {
                text = "\u2022  $ind"
                setTextColor(getColor(R.color.url_text_secondary))
                textSize = 13f
                setPadding(0, 4, 0, 4)
            }
            indicatorsContainer.addView(tv)
        }

        recommendationsContainer.removeAllViews()
        val recs = if (analysis.backendPrediction != null) {
            listOfNotNull(analysis.backendDisclaimer)
        } else {
            analysis.riskAssessment.recommendations.ifEmpty {
                listOf(getString(R.string.url_details_default_recommendation))
            }
        }
        recs.forEach { rec ->
            val tv = TextView(this).apply {
                text = "\u2022  $rec"
                setTextColor(getColor(R.color.url_text_secondary))
                textSize = 13f
                setPadding(0, 4, 0, 4)
            }
            recommendationsContainer.addView(tv)
        }
    }

    private companion object {
        val dateFormat get() = SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault())
    }
}
