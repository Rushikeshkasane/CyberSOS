package com.example.cybersos

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.io.IOException
import java.util.Date
import java.util.Locale

class QRDetailsActivity : AppCompatActivity() {

    private val navigationGuard = QrNavigationGuard()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_details)

        val isSample = intent.getBooleanExtra(EXTRA_QR_IS_SAMPLE, false)
        val contentExtra = intent.getStringExtra(EXTRA_QR_CONTENT).orEmpty()
        val analysis = intent.getBundleExtra(EXTRA_QR_ANALYSIS)
            ?.toQrContentAnalysis()
            ?: contentExtra.takeIf { it.isNotBlank() }?.let(QrContentAnalyzer::analyze)
        val content = contentExtra.ifBlank { analysis?.originalPayload.orEmpty() }
        val type = if (isSample) {
            intent.getStringExtra(EXTRA_QR_TYPE).orEmpty()
        } else {
            analysis?.payloadType?.name ?: intent.getStringExtra(EXTRA_QR_TYPE).orEmpty()
        }

        findViewById<ImageButton>(R.id.btnQrDetailsBack).setOnClickListener { finish() }
        val disclaimer = findViewById<TextView>(R.id.tvQrDetailsDisclaimer)
        when {
            isSample -> {
                disclaimer.setText(R.string.qr_sample_disclaimer)
                disclaimer.visibility = View.VISIBLE
            }
            analysis != null -> {
                disclaimer.setText(R.string.qr_detection_success)
                disclaimer.visibility = View.VISIBLE
            }
            else -> disclaimer.visibility = View.GONE
        }
        findViewById<TextView>(R.id.tvQrDetailsContent).text =
            content.ifBlank { getString(R.string.qr_no_content) }
        findViewById<TextView>(R.id.tvQrDetailsType).text =
            type.ifBlank { getString(R.string.qr_not_available) }
        val scannedAtMillis = intent.getLongExtra(EXTRA_QR_SCANNED_AT, 0L)
        findViewById<TextView>(R.id.tvQrDetailsDate).text =
            if (scannedAtMillis > 0L) {
                getString(
                    R.string.qr_scan_date_format,
                    scanDateFormat.format(Date(scannedAtMillis))
                )
            } else {
                getString(R.string.qr_scan_date_unavailable)
            }

        val isUrl = analysis?.payloadType == QrContentType.URL
        val isUpi = analysis?.payloadType == QrContentType.UPI
        val hasEmbeddedUrls = analysis?.payloadType == QrContentType.TEXT &&
            analysis.urls.isNotEmpty()
        val infoPanel = findViewById<View>(R.id.qrUrlInfoPanel)
        infoPanel.visibility = View.VISIBLE

        val urlHeading = findViewById<TextView>(R.id.tvQrUrlInfoHeading)
        val urlInfo = findViewById<TextView>(R.id.tvQrUrlInfo)
        val upiHeading = findViewById<TextView>(R.id.tvQrUpiInfoHeading)
        val upiInfo = findViewById<TextView>(R.id.tvQrUpiInfo)
        val showUrlInfo = !isUpi || isSample
        urlHeading.visibility = if (showUrlInfo) View.VISIBLE else View.GONE
        urlInfo.visibility = if (showUrlInfo) View.VISIBLE else View.GONE
        val showUpiInfo = isSample || isUpi
        upiHeading.visibility = if (isSample || showUpiInfo) View.VISIBLE else View.GONE
        upiInfo.visibility = if (isSample || showUpiInfo) View.VISIBLE else View.GONE

        if (isSample) {
            urlHeading.setText(R.string.qr_url_information)
            urlInfo.setText(R.string.qr_url_host_sample)
            upiHeading.setText(R.string.qr_upi_information)
            upiInfo.setText(R.string.qr_not_applicable)
        } else if (isUrl) {
            urlHeading.setText(R.string.qr_url_information)
            urlInfo.text = getString(
                R.string.qr_details_url_full_format,
                analysis?.originalPayload.orEmpty(),
                analysis?.formatExtractedInformation(this).orEmpty()
            )
        } else if (isUpi) {
            upiHeading.setText(R.string.qr_upi_information)
            upiInfo.text = analysis?.formatExtractedInformation(this).orEmpty()
        } else if (hasEmbeddedUrls) {
            urlHeading.setText(R.string.qr_embedded_urls_heading)
            urlInfo.text = analysis?.formatExtractedInformation(this).orEmpty()
        } else {
            urlHeading.setText(R.string.qr_extracted_information)
            urlInfo.text = analysis?.originalPayload
                ?.takeIf { it.isNotBlank() }
                ?: getString(R.string.qr_other_extracted_info)
        }

        val riskAssessment = analysis?.riskAssessment?.takeUnless { isSample }
        val riskColor = when (riskAssessment?.level) {
            QrRiskLevel.LOW -> R.color.risk_low
            QrRiskLevel.MEDIUM -> R.color.risk_medium
            QrRiskLevel.HIGH -> R.color.risk_high
            null -> R.color.text_muted
        }
        findViewById<TextView>(R.id.tvQrDetailsRiskScore).apply {
            text = riskAssessment?.score?.let { getString(R.string.qr_score_format, it) }
                ?: getString(R.string.qr_score_unknown)
            setTextColor(getColor(riskColor))
        }
        findViewById<TextView>(R.id.tvQrDetailsRiskLevel).apply {
            text = riskAssessment?.level?.name ?: getString(R.string.qr_not_available)
            setTextColor(getColor(riskColor))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                getColor(
                    when (riskAssessment?.level) {
                        QrRiskLevel.LOW -> R.color.risk_low_bg
                        QrRiskLevel.MEDIUM -> R.color.risk_medium_bg
                        QrRiskLevel.HIGH -> R.color.risk_high_bg
                        null -> R.color.chip_bg
                    }
                )
            )
        }
        findViewById<TextView>(R.id.tvQrDetailsRiskDisclaimer).setText(
            when {
                isSample -> R.string.qr_sample_disclaimer
                riskAssessment != null -> R.string.qr_risk_score_disclaimer
                else -> R.string.qr_risk_not_available
            }
        )

        val indicators = analysis?.suspiciousIndicators.orEmpty()
        val indicatorsContainer = findViewById<LinearLayout>(R.id.qrDetailsIndicators)
        indicatorsContainer.removeAllViews()
        indicators.forEach { indicator ->
            indicatorsContainer.addView(createAnalysisRow(indicator, riskColor))
        }
        findViewById<TextView>(R.id.tvQrDetailsIndicatorsEmpty).apply {
            visibility = if (indicators.isEmpty()) View.VISIBLE else View.GONE
            text = when {
                isSample -> getString(R.string.qr_result_reason_unavailable)
                analysis != null -> getString(R.string.qr_no_indicators_triggered)
                else -> getString(R.string.qr_indicators_not_assessed)
            }
        }

        val riskReasons = riskAssessment?.reasons.orEmpty()
        val reasonsContainer = findViewById<LinearLayout>(R.id.qrDetailsReasons)
        reasonsContainer.removeAllViews()
        riskReasons.forEach { reason ->
            reasonsContainer.addView(
                createAnalysisRow(
                    getString(R.string.qr_risk_reason_format, reason.points, reason.description),
                    riskColor
                )
            )
        }
        findViewById<TextView>(R.id.tvQrDetailsReasonsEmpty).apply {
            visibility = if (riskReasons.isEmpty()) View.VISIBLE else View.GONE
            text = when {
                isSample -> getString(R.string.qr_result_reason_unavailable)
                riskAssessment != null -> getString(R.string.qr_no_risk_reasons)
                else -> getString(R.string.qr_risk_not_available)
            }
        }
        val recommendations = riskAssessment?.recommendations.orEmpty()
        findViewById<TextView>(R.id.tvQrDetailsRecommendations).text =
            recommendations.takeIf { it.isNotEmpty() }
                ?.joinToString(separator = "\n") { "• $it" }
                ?: getString(R.string.qr_details_recommendations)
        lifecycleScope.launch {
            try {
                QrScannerSettingsRepository.getInstance(applicationContext)
                    .preferences.collect { preferences ->
                        val visibility = if (preferences.showSecurityRecommendations) {
                            View.VISIBLE
                        } else {
                            View.GONE
                        }
                        findViewById<TextView>(R.id.tvQrDetailsRecommendationsHeading)
                            .visibility = visibility
                        findViewById<TextView>(R.id.tvQrDetailsRecommendations)
                            .visibility = visibility
                    }
            } catch (error: IOException) {
                Log.e(TAG, "Could not read QR recommendation preference", error)
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this@QRDetailsActivity,
                        R.string.qr_settings_storage_error,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        findViewById<AppCompatButton>(R.id.btnQrCopyContent).setOnClickListener {
            if (content.isBlank()) {
                Toast.makeText(this, R.string.qr_no_content, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(getString(R.string.qr_decoded_content), content)
            )
            Toast.makeText(this, R.string.qr_content_copied, Toast.LENGTH_SHORT).show()
        }
        findViewById<AppCompatButton>(R.id.btnQrDetailsScanAgain).setOnClickListener {
            navigationGuard.navigate(
                this,
                android.content.Intent(this, QRScannerActivity::class.java),
                finishCurrent = true
            )
        }
        findViewById<AppCompatButton>(R.id.btnQrDetailsBackHistory).setOnClickListener {
            navigationGuard.navigate(
                this,
                android.content.Intent(this, QRHistoryActivity::class.java).apply {
                    flags = android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                finishCurrent = true
            )
        }
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
    }

    private fun createAnalysisRow(text: String, tint: Int): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(7), 0, dp(7))
            addView(
                ImageView(this@QRDetailsActivity).apply {
                    setImageResource(R.drawable.ic_warning)
                    imageTintList = android.content.res.ColorStateList.valueOf(getColor(tint))
                    contentDescription = null
                },
                LinearLayout.LayoutParams(dp(18), dp(18))
            )
            addView(
                TextView(this@QRDetailsActivity).apply {
                    this.text = text
                    setTextColor(getColor(R.color.text_secondary))
                    textSize = 13f
                    setLineSpacing(dp(2).toFloat(), 1f)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                }
            )
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val TAG = "QRDetailsActivity"
        val scanDateFormat = SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault())
    }
}
