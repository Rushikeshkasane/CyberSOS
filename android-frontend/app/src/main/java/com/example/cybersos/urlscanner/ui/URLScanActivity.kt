package com.example.cybersos.urlscanner.ui

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import com.example.cybersos.AnalysisApi
import com.example.cybersos.BuildConfig
import com.example.cybersos.UrlAnalysisApiResponse
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import com.example.cybersos.urlscanner.analyzer.UrlContentAnalyzer
import com.example.cybersos.urlscanner.model.UrlAnalysisResult
import com.example.cybersos.urlscanner.model.UrlRiskAssessment
import com.example.cybersos.urlscanner.model.UrlRiskLevel
import com.example.cybersos.urlscanner.model.UrlRiskReason
import com.example.cybersos.urlscanner.model.toBundle
import com.example.cybersos.urlscanner.repository.UrlScanHistoryRepository
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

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
        findViewById<ImageButton>(R.id.btnUrlScanBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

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
                    val localAnalysis = UrlContentAnalyzer.analyze(url)
                    try {
                        val serverAnalysis = AnalysisApi(BuildConfig.API_BASE_URL).analyzeUrl(url)
                        mergeWithServerAnalysis(localAnalysis, serverAnalysis)
                    } catch (error: Exception) {
                        Log.w(TAG, "Backend URL analysis unavailable; using local analysis", error)
                        localAnalysis
                    }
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
                Log.e(TAG, "Local URL analysis failed", error)
                navigationGuard.reset()
                tvUrlScanStepMessage.text = getString(R.string.url_scanning_error)
                btnRetry.visibility = View.VISIBLE
            } finally {
                isAnalyzing = false
                if (!isDestroyed && !isFinishing) {
                    progress.visibility = View.GONE
                }
            }
        }
    }

    private fun mergeWithServerAnalysis(
        local: UrlAnalysisResult,
        server: UrlAnalysisApiResponse
    ): UrlAnalysisResult {
        val isPhishing = server.predictedClass == "phishing"
        val score = if (isPhishing) {
            (server.modelScore * 100).toInt().coerceIn(60, 100)
        } else {
            ((1.0 - server.modelScore) * 100).toInt().coerceIn(0, 39)
        }
        val level = when {
            isPhishing && score >= 60 -> UrlRiskLevel.HIGH
            isPhishing && score >= 30 -> UrlRiskLevel.MEDIUM
            else -> UrlRiskLevel.LOW
        }
        val reasons = buildList {
            addAll(local.riskAssessment.reasons)
            add(UrlRiskReason(server.warning, server.modelScore.times(100).toInt()))
        }.distinctBy { it.description }
        val recommendations = buildList {
            addAll(local.riskAssessment.recommendations)
            add(server.disclaimer)
        }.distinct()

        return local.copy(
            isPhishingPattern = isPhishing || local.isPhishingPattern,
            indicators = (local.indicators + server.warning).distinct(),
            riskAssessment = UrlRiskAssessment(
                score = maxOf(local.riskAssessment.score, score),
                level = if (level == UrlRiskLevel.HIGH) level
                    else if (local.riskAssessment.level == UrlRiskLevel.HIGH) UrlRiskLevel.HIGH
                    else level,
                reasons = reasons,
                recommendations = recommendations,
                isLimited = false
            )
        )
    }

    private companion object {
        const val TAG = "URLScanActivity"
    }
}
