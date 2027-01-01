
package com.example.cybersos

import android.content.res.ColorStateList
import android.content.Intent
import android.view.Gravity
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.security.manual.withBackendUnavailable
import com.example.cybersos.security.manual.ManualDetectionManager
import com.example.cybersos.security.manual.withLocalThreatResult
import com.example.cybersos.runBackendWithLocalFallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.UUID

internal const val EXTRA_QR_CONTENT = "com.example.cybersos.extra.QR_CONTENT"
internal const val EXTRA_QR_TYPE = "com.example.cybersos.extra.QR_TYPE"
internal const val EXTRA_QR_ANALYSIS = "com.example.cybersos.extra.QR_ANALYSIS"
internal const val EXTRA_QR_IS_SAMPLE = "com.example.cybersos.extra.QR_IS_SAMPLE"
internal const val EXTRA_QR_FROM_HISTORY = "com.example.cybersos.extra.QR_FROM_HISTORY"
internal const val EXTRA_QR_SCANNED_AT = "com.example.cybersos.extra.QR_SCANNED_AT"
internal const val EXTRA_QR_SCAN_EVENT_ID = "com.example.cybersos.extra.QR_SCAN_EVENT_ID"
internal const val EXTRA_QR_MULTIPLE_COUNT = "com.example.cybersos.extra.QR_MULTIPLE_COUNT"
internal const val EXTRA_QR_RISK_LEVEL = "com.example.cybersos.extra.QR_RISK_LEVEL"
internal const val EXTRA_QR_RISK_SCORE = "com.example.cybersos.extra.QR_RISK_SCORE"
internal const val EXTRA_QR_REASONS = "com.example.cybersos.extra.QR_REASONS"
internal const val EXTRA_QR_RECOMMENDED_ACTION =
    "com.example.cybersos.extra.QR_RECOMMENDED_ACTION"

class QRResultActivity : QrThemeActivity() {

    private val navigationGuard = QrNavigationGuard()
    private val manualDetectionManager = ManualDetectionManager()
    private var scannedAtMillis: Long = 0L
    private var currentAnalysis: QrContentAnalysis? = null
    private var currentApiClassification: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_result)
        QrBottomNavigation.bind(this, QrBottomTab.SCAN, navigationGuard)

        val isSample = intent.getBooleanExtra(EXTRA_QR_IS_SAMPLE, false)
        val isFromHistory = intent.getBooleanExtra(EXTRA_QR_FROM_HISTORY, false)
        val content = intent.getStringExtra(EXTRA_QR_CONTENT).orEmpty()

        val initialAnalysis = intent.getBundleExtra(EXTRA_QR_ANALYSIS)
            ?.toQrContentAnalysis()
            ?: content.takeIf { it.isNotBlank() }?.let(QrContentAnalyzer::analyze)

        currentApiClassification =
            savedInstanceState?.getString(KEY_QR_API_CLASSIFICATION)

        val savedScanTime =
            savedInstanceState?.getLong(EXTRA_QR_SCANNED_AT, 0L) ?: 0L
        val intentScanTime = intent.getLongExtra(EXTRA_QR_SCANNED_AT, 0L)

        scannedAtMillis = when {
            savedScanTime > 0L -> savedScanTime
            intentScanTime > 0L -> intentScanTime
            !isSample && content.isNotBlank() -> System.currentTimeMillis()
            else -> 0L
        }

        val shouldHandleCompletedScan = !isSample && !isFromHistory &&
            savedInstanceState == null &&
            content.isNotBlank() &&
            initialAnalysis?.originalPayload?.isNotBlank() == true

        val analysisForCompletedScan =
            initialAnalysis?.takeIf { shouldHandleCompletedScan }

        val localThreatResult = if (shouldHandleCompletedScan) {
            manualDetectionManager.analyzeQrContent(content, scannedAtMillis)
        } else {
            null
        }

        val initialAnalysisWithLocalResult =
            localThreatResult?.let { result ->
                initialAnalysis?.withLocalThreatResult(result)
            } ?: initialAnalysis

        currentAnalysis = initialAnalysisWithLocalResult

        val scanEventId =
            intent.getStringExtra(EXTRA_QR_SCAN_EVENT_ID)
                ?: UUID.randomUUID().toString()

        findViewById<ImageButton>(R.id.btnQrResultBack)
            .setOnClickListener { finish() }

        val resultNotice =
            findViewById<TextView>(R.id.tvQrSampleDisclaimer)

        when {
            isSample -> {
                resultNotice.setText(R.string.qr_sample_disclaimer)
                resultNotice.visibility = View.VISIBLE
            }

            else -> resultNotice.visibility = View.GONE
        }

        val detectedCount =
            intent.getIntExtra(EXTRA_QR_MULTIPLE_COUNT, 0)

        val multipleNotice =
            findViewById<TextView>(R.id.tvQrMultipleNotice)

        if (detectedCount > 1) {
            multipleNotice.text =
                getString(R.string.qr_multiple_codes_found, detectedCount)
            multipleNotice.visibility = View.VISIBLE
        }

        bindAnalysisUi(initialAnalysisWithLocalResult, isSample, content)

        val apiLoading =
            findViewById<View>(R.id.qrApiLoadingContainer)

        lifecycleScope.launch {
            var firstPreferences = true

            try {
                QrScannerSettingsRepository.getInstance(applicationContext)
                    .preferences.collect { preferences ->

                        val recommendationsView =
                            findViewById<View>(R.id.tvQrRecommendedAction)

                        val recommendationsCard =
                            recommendationsView.parent as? View

                        val visibility =
                            if (preferences.showSecurityRecommendations) {
                                View.VISIBLE
                            } else {
                                View.GONE
                            }

                        recommendationsView.visibility = visibility
                        recommendationsCard?.visibility = visibility

                        if (firstPreferences) {
                            firstPreferences = false

                            if (analysisForCompletedScan != null) {
                                apiLoading.visibility = View.VISIBLE

                                val backendAttempt = try {
                                    withContext(Dispatchers.IO) {
                                        runBackendWithLocalFallback(
                                            backendCall = {
                                                AnalysisApi(BuildConfig.API_BASE_URL)
                                                    .analyzeQr(
                                                        content,
                                                        analysisForCompletedScan
                                                            .payloadType.name
                                                    )
                                            },
                                            localFallback = { failure ->
                                                (
                                                    initialAnalysisWithLocalResult
                                                        ?: analysisForCompletedScan
                                                    ).withBackendUnavailable(failure)
                                            }
                                        )
                                    }
                                } finally {
                                    apiLoading.visibility = View.GONE
                                }

                                val finalAnalysis = when (backendAttempt) {

                                    is BackendAttempt.Remote -> {
                                        val apiResponse = backendAttempt.value

                                        val mergedAnalysis =
                                            analysisForCompletedScan
                                                .mergeWithApiResponse(apiResponse)

                                        val effectiveAnalysis =
                                            localThreatResult?.let {
                                                mergedAnalysis.withLocalThreatResult(it)
                                            } ?: mergedAnalysis

                                        currentAnalysis = effectiveAnalysis
                                        currentApiClassification =
                                            apiResponse.classification

                                        bindAnalysisUi(
                                            effectiveAnalysis,
                                            isSample,
                                            content,
                                            apiResponse.classification
                                        )

                                        effectiveAnalysis
                                    }

                                    is BackendAttempt.LocalFallback -> {
                                        Toast.makeText(
                                            this@QRResultActivity,
                                            R.string.qr_api_offline_notice,
                                            Toast.LENGTH_LONG
                                        ).show()

                                        backendAttempt.value.also {
                                            currentAnalysis = it
                                            bindAnalysisUi(it, isSample, content)
                                        }
                                    }
                                }

                                if (preferences.saveScanHistory) {
                                    QrScanHistoryRepository
                                        .getInstance(applicationContext)
                                        .addAnalysis(
                                            eventId = scanEventId,
                                            analysis = finalAnalysis,
                                            scannedAtMillis = scannedAtMillis
                                        ) {
                                            if (!isFinishing && !isDestroyed) {
                                                Toast.makeText(
                                                    this@QRResultActivity,
                                                    R.string.qr_history_save_error,
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                }

                                if (preferences.riskWarningNotifications) {
                                    QrRiskWarningNotifier.notifyForAnalysis(
                                        this@QRResultActivity,
                                        finalAnalysis,
                                        scanEventId
                                    )
                                }
                            }
                        }
                    }
            } catch (error: IOException) {
                Log.e(TAG, "Could not read QR scanner preferences", error)

                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this@QRResultActivity,
                        R.string.qr_settings_storage_error,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        findViewById<AppCompatButton>(R.id.btnQrViewDetails)
            .setOnClickListener {
                navigationGuard.navigate(
                    this,
                    Intent(this, QRDetailsActivity::class.java).apply {
                        putExtra(EXTRA_QR_IS_SAMPLE, isSample)
                        putExtra(EXTRA_QR_CONTENT, content)

                        putExtra(
                            EXTRA_QR_TYPE,
                            currentAnalysis?.payloadType?.name
                                ?: intent.getStringExtra(EXTRA_QR_TYPE).orEmpty()
                        )

                        putExtra(EXTRA_QR_SCANNED_AT, scannedAtMillis)

                        currentAnalysis?.let {
                            putExtra(EXTRA_QR_ANALYSIS, it.toBundle())
                        }
                    }
                )
            }

        findViewById<AppCompatButton>(R.id.btnQrScanAnother)
            .setOnClickListener {
                navigationGuard.navigate(
                    this,
                    Intent(this, QRScannerActivity::class.java),
                    finishCurrent = true
                )
            }
    }

    private fun bindAnalysisUi(
        analysis: QrContentAnalysis?,
        isSample: Boolean,
        content: String,
        apiClassification: String? = currentApiClassification
    ) {
        val type = if (isSample) {
            intent.getStringExtra(EXTRA_QR_TYPE).orEmpty()
        } else {
            analysis?.payloadType?.name
                ?: intent.getStringExtra(EXTRA_QR_TYPE).orEmpty()
        }

        val assessment = analysis?.riskAssessment?.takeUnless { isSample }

        val risk = assessment?.let { result ->
            when (result.level) {
                QrRiskLevel.LOW ->
                    Triple(
                        R.string.qr_risk_low,
                        R.color.qr_safe,
                        R.color.qr_safe_soft
                    )

                QrRiskLevel.MEDIUM ->
                    Triple(
                        R.string.qr_risk_medium,
                        R.color.qr_warning,
                        R.color.qr_warning_soft
                    )

                QrRiskLevel.HIGH ->
                    Triple(
                        R.string.qr_risk_high,
                        R.color.qr_danger,
                        R.color.qr_danger_soft
                    )
            }
        } ?: when (
            intent.getStringExtra(EXTRA_QR_RISK_LEVEL)
                ?.uppercase(Locale.ROOT)
                ?.replace('_', ' ')
                ?.replace('-', ' ')
        ) {
            "LOW", "SAFE" ->
                Triple(
                    R.string.qr_status_safe,
                    R.color.qr_safe,
                    R.color.qr_safe_soft
                )

            "MEDIUM", "SUSPICIOUS" ->
                Triple(
                    R.string.qr_status_suspicious,
                    R.color.qr_warning,
                    R.color.qr_warning_soft
                )

            "HIGH", "HIGH RISK", "DANGEROUS" ->
                Triple(
                    R.string.qr_status_high_risk,
                    R.color.qr_danger,
                    R.color.qr_danger_soft
                )

            else -> null
        }

        val riskStatus = findViewById<TextView>(R.id.tvQrRiskStatus)

        if (risk != null) {
            riskStatus.setText(risk.first)
            riskStatus.setTextColor(getColor(risk.second))

            riskStatus.backgroundTintList =
                ColorStateList.valueOf(getColor(risk.third))

            findViewById<View>(R.id.qrScoreCircle).backgroundTintList =
                ColorStateList.valueOf(getColor(risk.third))
        }

        val score = assessment?.score
            ?: intent.getIntExtra(EXTRA_QR_RISK_SCORE, -1)
                .takeIf { it in 0..100 }

        findViewById<TextView>(R.id.tvQrRiskScore).text =
            score?.toString() ?: getString(R.string.qr_score_unknown)

        findViewById<TextView>(R.id.tvQrRiskScore).setTextColor(
            getColor(risk?.second ?: R.color.qr_primary)
        )

        findViewById<TextView>(R.id.tvQrRiskDisclaimer).setText(
            if (assessment?.isLimited == true) {
                R.string.qr_risk_limited_notice
            } else {
                R.string.qr_risk_score_disclaimer
            }
        )

        findViewById<TextView>(R.id.tvQrDecodedContent).text =
            content.ifBlank { getString(R.string.qr_no_content) }

        val displayedType =
            type.ifBlank { getString(R.string.qr_not_available) }

        findViewById<TextView>(R.id.tvQrPayloadType).text =
            apiClassification
                ?.takeIf { it.isNotBlank() }
                ?.let {
                    getString(
                        R.string.qr_payload_classification_format,
                        displayedType,
                        it
                    )
                }
                ?: displayedType

        findViewById<TextView>(R.id.tvQrExtractedInformation).text =
            analysis?.formatExtractedInformation(this)
                ?: getString(R.string.qr_other_extracted_info)

        val externalReasons =
            intent.getStringArrayListExtra(EXTRA_QR_REASONS)
                ?.filter { it.isNotBlank() }
                .orEmpty()

        val indicators = analysis?.suspiciousIndicators.orEmpty()

        val indicatorFallback = when {
            isSample ->
                getString(R.string.qr_result_reason_unavailable)

            assessment?.isLimited == true ->
                getString(R.string.qr_unknown_content_indicators)

            assessment != null ->
                getString(R.string.qr_no_indicators_triggered)

            else ->
                getString(R.string.qr_result_no_security_checks)
        }

        val indicatorsEmptyState =
            findViewById<TextView>(R.id.tvQrAnalysisReason)

        val indicatorRows =
            findViewById<LinearLayout>(R.id.qrIndicatorsContainer)

        if (indicators.isEmpty()) {
            indicatorsEmptyState.text = indicatorFallback

            if (assessment?.level == QrRiskLevel.LOW) {
                indicatorsEmptyState.setCompoundDrawablesWithIntrinsicBounds(
                    R.drawable.ic_check_circle,
                    0,
                    0,
                    0
                )
                indicatorsEmptyState.compoundDrawablePadding = dp(8)
            } else {
                indicatorsEmptyState.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    0,
                    0,
                    0
                )
            }

            indicatorsEmptyState.visibility = View.VISIBLE
            indicatorRows.visibility = View.GONE
        } else {
            indicatorsEmptyState.visibility = View.GONE
            indicatorRows.visibility = View.VISIBLE
            indicatorRows.removeAllViews()

            val indicatorColor =
                getColor(risk?.second ?: R.color.qr_warning)

            indicators.forEach { indicator ->
                indicatorRows.addView(
                    createIndicatorRow(indicator, indicatorColor)
                )
            }
        }

        val assessmentReasons = assessment?.reasons
            ?.map { reason ->
                if (reason.points > 0) {
                    getString(
                        R.string.qr_risk_reason_format,
                        reason.points,
                        reason.description
                    )
                } else {
                    "• ${reason.description}"
                }
            }
            .orEmpty()

        val riskReasonFallback = when {
            isSample ->
                getString(R.string.qr_result_reason_unavailable)

            assessment?.isLimited == true ->
                getString(R.string.qr_risk_limited_notice)

            assessment != null ->
                getString(R.string.qr_no_risk_reasons)

            else ->
                externalReasons.joinToString(separator = "\n") { "• $it" }
                    .ifBlank {
                        getString(R.string.qr_result_no_reasons)
                    }
        }

        findViewById<TextView>(R.id.tvQrRiskReasons).text =
            assessmentReasons.joinToString(separator = "\n")
                .ifBlank { riskReasonFallback }

        findViewById<TextView>(R.id.tvQrRecommendedAction).text =
            assessment?.recommendations
                ?.takeIf { it.isNotEmpty() }
                ?.joinToString("\n")
                ?: intent.getStringExtra(EXTRA_QR_RECOMMENDED_ACTION)
                    ?.takeIf { it.isNotBlank() }
                ?: getString(R.string.qr_result_default_recommendation)
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(EXTRA_QR_SCANNED_AT, scannedAtMillis)

        currentApiClassification?.let {
            outState.putString(KEY_QR_API_CLASSIFICATION, it)
        }

        super.onSaveInstanceState(outState)
    }

    private fun createIndicatorRow(
        indicator: String,
        indicatorColor: Int
    ): View =
        LinearLayout(this).apply {
            gravity = Gravity.TOP
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))

            addView(
                ImageView(this@QRResultActivity).apply {
                    setImageResource(R.drawable.ic_warning)
                    imageTintList =
                        ColorStateList.valueOf(indicatorColor)
                    contentDescription = null
                },
                LinearLayout.LayoutParams(dp(18), dp(18))
            )

            addView(
                TextView(this@QRResultActivity).apply {
                    text = indicator
                    setTextColor(getColor(R.color.qr_text_secondary))
                    textSize = 13f
                    setLineSpacing(dp(2).toFloat(), 1f)
                },
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginStart = dp(10)
                }
            )
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val TAG = "QRResultActivity"
        const val KEY_QR_API_CLASSIFICATION = "qr_api_classification"
    }
}

internal fun QrContentAnalysis.mergeWithApiResponse(
    apiResponse: QrAnalysisApiResponse
): QrContentAnalysis {

    val level = try {
        QrRiskLevel.valueOf(apiResponse.riskLevel)
    } catch (_: IllegalArgumentException) {
        this.riskAssessment.level
    }

    val type = try {
        QrContentType.valueOf(apiResponse.payloadType)
    } catch (_: IllegalArgumentException) {
        this.payloadType
    }

    val reasonsList =
        apiResponse.reasons.map { QrRiskReason(it, 0) }

    val newAssessment = QrRiskAssessment(
        score = apiResponse.riskScore,
        level = level,
        reasons = if (reasonsList.isNotEmpty()) {
            reasonsList
        } else {
            this.riskAssessment.reasons
        },
        recommendations = if (apiResponse.recommendation.isNotBlank()) {
            listOf(apiResponse.recommendation)
        } else {
            this.riskAssessment.recommendations
        },
        isLimited = type == QrContentType.OTHER
    )

    return this.copy(
        payloadType = type,
        suspiciousIndicators = if (apiResponse.reasons.isNotEmpty()) {
            apiResponse.reasons
        } else {
            this.suspiciousIndicators
        },
        riskAssessment = newAssessment
    )
}
