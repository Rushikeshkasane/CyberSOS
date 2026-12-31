package com.example.cybersos.urlscanner.ui

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import com.example.cybersos.urlscanner.model.toBundle
import com.example.cybersos.urlscanner.repository.UrlScanHistoryRepository
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.net.URI
import java.util.Locale
import com.example.cybersos.AnalysisApi
import com.example.cybersos.BuildConfig
import com.example.cybersos.UrlAnalysisApiResponse
import com.example.cybersos.urlscanner.model.UrlAnalysisResult
import com.example.cybersos.urlscanner.model.UrlRiskAssessment
import com.example.cybersos.urlscanner.model.UrlRiskLevel
import com.example.cybersos.urlscanner.model.UrlRiskReason

class URLScanActivity : QrThemeActivity() {

    private val navigationGuard = UrlNavigationGuard()
    private lateinit var progress: ProgressBar
    private lateinit var tvUrlScanTarget: TextView
    private lateinit var tvUrlScanStepMessage: TextView
    private lateinit var btnRetry: androidx.appcompat.widget.AppCompatButton
    private var isAnalyzing = false
    private var targetUrl = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_url_scan)

        progress = findViewById(R.id.progressUrlScanActivity)
        tvUrlScanTarget = findViewById(R.id.tvUrlScanTarget)
        tvUrlScanStepMessage = findViewById(R.id.tvUrlScanStepMessage)
        btnRetry = findViewById(R.id.btnUrlScanRetry)

        targetUrl = intent.getStringExtra(URLDashboardActivity.EXTRA_URL_INPUT).orEmpty()
        tvUrlScanTarget.text = targetUrl.ifBlank { getString(R.string.url_scan_target_missing) }
        btnRetry.setOnClickListener { startScanning(targetUrl) }

        startScanning(targetUrl)
    }

    private fun startScanning(url: String) {
        if (isAnalyzing) return
        isAnalyzing = true
        progress.visibility = View.VISIBLE
        btnRetry.visibility = View.GONE
        tvUrlScanStepMessage.text = getString(R.string.url_progress_step1)

        lifecycleScope.launch {
            try {
                val analysis = withContext(Dispatchers.IO) {
                    val response = AnalysisApi(BuildConfig.API_BASE_URL).analyzeUrl(url)
                    buildApiAnalysis(url, response)
                }
                val scannedAt = System.currentTimeMillis()
                val eventId = UUID.randomUUID().toString()

                UrlScanHistoryRepository.getInstance(applicationContext)
                    .addAnalysis(eventId, analysis, scannedAt)

                val intent = Intent(this@URLScanActivity, URLResultActivity::class.java).apply {
                    putExtra(URLDashboardActivity.EXTRA_URL_ANALYSIS, analysis.toBundle())
                    putExtra(URLDashboardActivity.EXTRA_URL_SCANNED_AT, scannedAt)
                }
                if (navigationGuard.navigate(this@URLScanActivity, intent)) {
                    finish()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "URL backend analysis failed", error)
                navigationGuard.reset()
                tvUrlScanStepMessage.text = error.message
                    ?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.url_scanning_error)
                btnRetry.visibility = View.VISIBLE
            } finally {
                isAnalyzing = false
                if (!isDestroyed && !isFinishing) {
                    progress.visibility = View.GONE
                }
            }
        }
    }

    private fun buildApiAnalysis(
        originalUrl: String,
        response: UrlAnalysisApiResponse
    ): UrlAnalysisResult {
        val uri = try {
            URI(response.submittedUrl)
        } catch (_: Exception) {
            null
        }
        val hostname = uri?.host
            ?.trimEnd('.')
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        val isPhishing = response.predictedClass == "phishing"
        val score = (response.modelScore * 100.0).toInt().coerceIn(0, 100)
        val level = if (isPhishing) UrlRiskLevel.HIGH else UrlRiskLevel.LOW

        return UrlAnalysisResult(
            originalUrl = originalUrl,
            normalizedUrl = response.submittedUrl,
            domain = hostname,
            hostname = hostname,
            scheme = uri?.scheme?.lowercase(Locale.ROOT),
            usesIpAddress = false,
            isKnownShortener = false,
            isPhishingPattern = isPhishing,
            isFakeGovernmentOrBank = false,
            indicators = listOf(response.warning),
            riskAssessment = UrlRiskAssessment(
                score = score,
                level = level,
                reasons = listOf(UrlRiskReason(response.warning, score)),
                recommendations = listOf(
                    if (isPhishing) {
                        "Do not enter credentials or financial information."
                    } else {
                        "Verify the website independently before entering sensitive information."
                    },
                    response.disclaimer
                ),
                isLimited = false
            )
        )
    }

    private companion object {
        const val TAG = "URLScanActivity"
    }
}
