package com.example.cybersos.urlscanner.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import com.example.cybersos.urlscanner.model.UrlAnalysisResult
import com.example.cybersos.urlscanner.model.UrlRiskLevel
import com.example.cybersos.urlscanner.model.toBundle
import com.example.cybersos.urlscanner.model.toUrlAnalysisResult

class URLResultActivity : QrThemeActivity() {

    private val navigationGuard = UrlNavigationGuard()

    private lateinit var btnBack: ImageButton
    private lateinit var badgeHeader: View
    private lateinit var ivShield: ImageView
    private lateinit var tvStatusLabel: TextView
    private lateinit var tvDomain: TextView
    private lateinit var tvSummary: TextView
    private lateinit var tvScore: TextView
    private lateinit var tvScannedUrl: TextView
    private lateinit var tvScanInfo: TextView
    private lateinit var tvWhyTitle: TextView
    private lateinit var indicatorsContainer: LinearLayout
    private lateinit var tvRecommendation: TextView
    private lateinit var tvDisclaimerNote: TextView
    private lateinit var tvBackendMetrics: TextView
    private lateinit var tvRecommendationTitle: TextView
    private lateinit var tvLimitationsTitle: TextView
    private lateinit var btnScanAnother: AppCompatButton
    private lateinit var btnViewDetails: AppCompatButton

    private var analysisResult: UrlAnalysisResult? = null
    private var scannedAtMillis: Long = System.currentTimeMillis()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_url_result)

        btnBack = findViewById(R.id.btnUrlResultBack)
        badgeHeader = findViewById(R.id.urlResultBadgeHeader)
        ivShield = findViewById(R.id.ivUrlResultShield)
        tvStatusLabel = findViewById(R.id.tvUrlResultStatusLabel)
        tvDomain = findViewById(R.id.tvUrlResultDomain)
        tvSummary = findViewById(R.id.tvUrlResultSummary)
        tvScore = findViewById(R.id.tvUrlResultScore)
        tvScannedUrl = findViewById(R.id.tvUrlResultScannedUrl)
        tvScanInfo = findViewById(R.id.tvUrlResultScanInfo)
        tvWhyTitle = findViewById(R.id.tvUrlResultWhyTitle)
        indicatorsContainer = findViewById(R.id.urlResultIndicatorsContainer)
        tvRecommendation = findViewById(R.id.tvUrlResultRecommendation)
        tvDisclaimerNote = findViewById(R.id.tvUrlResultDisclaimerNote)
        tvBackendMetrics = findViewById(R.id.tvUrlResultBackendMetrics)
        tvRecommendationTitle = findViewById(R.id.tvUrlResultRecommendationTitle)
        tvLimitationsTitle = findViewById(R.id.tvUrlResultLimitationsTitle)
        btnScanAnother = findViewById(R.id.btnUrlResultScanAnother)
        btnViewDetails = findViewById(R.id.btnUrlResultViewDetails)

        val bundle = intent.getBundleExtra(URLDashboardActivity.EXTRA_URL_ANALYSIS)
        scannedAtMillis = intent.getLongExtra(URLDashboardActivity.EXTRA_URL_SCANNED_AT, System.currentTimeMillis())

        if (bundle != null) {
            analysisResult = bundle.toUrlAnalysisResult()
        }

        setupListeners()
        renderResult()
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
    }

    private fun setupListeners() {
        btnBack.setOnClickListener { finish() }

        btnScanAnother.setOnClickListener {
            val intent = Intent(this, URLDashboardActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            navigationGuard.navigate(this, intent)
            finish()
        }

        btnViewDetails.setOnClickListener {
            val analysis = analysisResult ?: return@setOnClickListener
            val intent = Intent(this, URLDetailsActivity::class.java).apply {
                putExtra(URLDashboardActivity.EXTRA_URL_ANALYSIS, analysis.toBundle())
                putExtra(URLDashboardActivity.EXTRA_URL_SCANNED_AT, scannedAtMillis)
            }
            navigationGuard.navigate(this, intent)
        }
    }

    private fun renderResult() {
        val analysis = analysisResult
        if (analysis == null) {
            renderUnavailableResult()
            return
        }

        tvDomain.text = analysis.domain.ifBlank {
            analysis.hostname.ifBlank { getString(R.string.url_result_unavailable_title) }
        }
        tvScannedUrl.text = analysis.originalUrl
        tvScanInfo.text = getString(
            R.string.url_result_scanned_at,
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(scannedAtMillis))
        )
        tvScanInfo.visibility = View.VISIBLE

        if (analysis.backendPrediction != null) {
            renderBackendResult(analysis)
            return
        }

        val risk = analysis.riskAssessment
        val state = when {
            risk.isLimited || risk.level == UrlRiskLevel.UNKNOWN || analysis.domain.isBlank() ->
                UrlRiskLevel.UNKNOWN
            risk.level == UrlRiskLevel.HIGH || risk.score >= 60 -> UrlRiskLevel.HIGH
            risk.level == UrlRiskLevel.MEDIUM || risk.score >= 30 -> UrlRiskLevel.MEDIUM
            risk.level == UrlRiskLevel.LOW && risk.score < 30 -> UrlRiskLevel.LOW
            else -> UrlRiskLevel.UNKNOWN
        }

        when (state) {
            UrlRiskLevel.HIGH -> {
                applyRiskStyle(R.color.url_danger_bg, R.color.url_danger, R.drawable.ic_shield_warning)
                tvStatusLabel.text = getString(R.string.url_result_high_risk_label)
                tvSummary.text = getString(R.string.url_result_high_risk_summary)
                tvScore.text = getString(R.string.url_result_score_format, risk.score)
                tvWhyTitle.text = getString(R.string.url_result_why_risky)
                tvRecommendation.text = getString(R.string.url_result_recommendation_high)
                tvDisclaimerNote.text = getString(R.string.url_result_unknown_note)
            }
            UrlRiskLevel.MEDIUM -> {
                applyRiskStyle(R.color.url_warning_bg, R.color.url_warning, R.drawable.ic_shield_warning)
                tvStatusLabel.text = getString(R.string.url_result_medium_risk_label)
                tvSummary.text = getString(R.string.url_result_medium_risk_summary)
                tvScore.text = getString(R.string.url_result_score_format, risk.score)
                tvWhyTitle.text = getString(R.string.url_result_why_risky)
                tvRecommendation.text = getString(R.string.url_result_medium_recommendation)
                tvDisclaimerNote.text = getString(R.string.url_result_unknown_note)
            }
            UrlRiskLevel.LOW -> {
                applyRiskStyle(R.color.url_safe_bg, R.color.url_safe, R.drawable.ic_shield_check)
                tvStatusLabel.text = getString(R.string.url_result_low_risk_label)
                tvSummary.text = getString(R.string.url_result_low_risk_summary)
                tvScore.text = getString(R.string.url_result_score_format, risk.score)
                tvWhyTitle.text = getString(R.string.url_result_checks_performed)
                tvRecommendation.text = getString(R.string.url_result_recommendation_low)
                tvDisclaimerNote.text = getString(R.string.url_result_low_risk_note)
            }
            UrlRiskLevel.UNKNOWN -> {
                applyRiskStyle(R.color.url_warning_bg, R.color.url_warning, R.drawable.ic_shield_unknown)
                tvStatusLabel.text = getString(R.string.url_result_unknown_label)
                tvSummary.text = getString(R.string.url_result_unknown_message)
                tvScore.text = getString(R.string.url_result_score_unavailable)
                tvWhyTitle.text = getString(R.string.url_result_checks_performed)
                tvRecommendation.text = getString(R.string.url_result_recommendation_unknown)
                tvDisclaimerNote.text = getString(R.string.url_result_unknown_note)
                btnScanAnother.text = getString(R.string.url_result_error_retry)
            }
        }

        indicatorsContainer.removeAllViews()
        val supplementalReasons = risk.reasons
            .map { it.description }
            .filter {
                it.startsWith("CLSE local rule analysis:") ||
                    it.startsWith("Backend URL")
            }
        val indicatorsToDisplay = when (state) {
            UrlRiskLevel.HIGH, UrlRiskLevel.MEDIUM ->
                risk.reasons.map { it.description }.ifEmpty {
                    listOf(getString(R.string.url_result_no_characteristics))
                }
            UrlRiskLevel.LOW ->
                listOf(getString(R.string.url_result_low_risk_message)) + supplementalReasons
            UrlRiskLevel.UNKNOWN ->
                listOf(getString(R.string.url_result_unknown_characteristics)) + supplementalReasons
        }

        indicatorsToDisplay.forEach { text ->
            val textView = TextView(this).apply {
                this.text = "\u2022  $text"
                setTextColor(getColor(R.color.url_text_secondary))
                textSize = 13f
                setPadding(0, 4, 0, 4)
            }
            indicatorsContainer.addView(textView)
        }
    }

    private fun renderBackendResult(analysis: UrlAnalysisResult) {
        val prediction = analysis.backendPrediction.orEmpty()
        val isPhishing = prediction == "phishing"
        val foreground = if (isPhishing) R.color.url_danger else R.color.url_safe
        val background = if (isPhishing) R.color.url_danger_bg else R.color.url_safe_bg
        applyRiskStyle(background, foreground, if (isPhishing) {
            R.drawable.ic_shield_warning
        } else {
            R.drawable.ic_shield_check
        })

        tvStatusLabel.text = getString(
            R.string.url_result_prediction_format,
            prediction.uppercase(Locale.ROOT)
        )
        tvSummary.text = analysis.backendWarning.orEmpty()
        tvScore.visibility = View.GONE
        tvBackendMetrics.visibility = View.VISIBLE
        tvBackendMetrics.text = analysis.modelScore?.let {
            getString(R.string.url_result_backend_score_format, it)
        }.orEmpty()

        tvWhyTitle.visibility = View.GONE
        indicatorsContainer.visibility = View.GONE
        tvRecommendationTitle.setText(R.string.url_result_backend_risk_title)
        tvRecommendation.text = getString(R.string.url_result_risk_level_not_provided)
        tvLimitationsTitle.setText(R.string.url_result_backend_disclaimer_title)
        tvDisclaimerNote.text = analysis.backendDisclaimer
            ?: getString(R.string.url_result_backend_model_disclaimer)
    }

    private fun applyRiskStyle(backgroundColor: Int, foregroundColor: Int, icon: Int) {
        val foreground = getColor(foregroundColor)
        badgeHeader.backgroundTintList = ColorStateList.valueOf(getColor(backgroundColor))
        ivShield.setImageResource(icon)
        ivShield.imageTintList = ColorStateList.valueOf(foreground)
        tvStatusLabel.setTextColor(foreground)
        tvScore.backgroundTintList = ColorStateList.valueOf(getColor(backgroundColor))
        tvScore.setTextColor(foreground)
    }

    private fun renderUnavailableResult() {
        applyRiskStyle(R.color.url_warning_bg, R.color.url_warning, R.drawable.ic_shield_unknown)
        tvStatusLabel.text = getString(R.string.url_result_unknown_label)
        tvDomain.text = getString(R.string.url_result_unavailable_title)
        tvSummary.text = getString(R.string.url_result_unavailable_summary)
        tvScore.text = getString(R.string.url_result_score_unavailable)
        tvScannedUrl.text = getString(R.string.url_result_unavailable_title)
        tvScanInfo.visibility = View.GONE
        tvWhyTitle.text = getString(R.string.url_result_checks_performed)
        tvRecommendation.text = getString(R.string.url_result_unavailable_recommendation)
        tvDisclaimerNote.text = getString(R.string.url_result_unknown_note)
        indicatorsContainer.removeAllViews()
        val textView = TextView(this).apply {
            text = "\u2022  ${getString(R.string.url_result_unavailable_characteristics)}"
            setTextColor(getColor(R.color.url_text_secondary))
            textSize = 13f
            setPadding(0, 4, 0, 4)
        }
        indicatorsContainer.addView(textView)
        btnViewDetails.visibility = View.GONE
        btnScanAnother.text = getString(R.string.url_result_error_retry)
        btnScanAnother.layoutParams = btnScanAnother.layoutParams.apply {
            width = ViewGroup.LayoutParams.MATCH_PARENT
            if (this is LinearLayout.LayoutParams) weight = 0f
        }
    }
}
