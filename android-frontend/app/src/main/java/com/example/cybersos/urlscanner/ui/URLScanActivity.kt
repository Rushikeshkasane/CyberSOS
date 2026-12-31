package com.example.cybersos.urlscanner.ui

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import com.example.cybersos.AnalysisApi
import com.example.cybersos.BackendAttempt
import com.example.cybersos.BuildConfig
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import com.example.cybersos.runBackendWithLocalFallback
import com.example.cybersos.security.manual.ManualDetectionManager
import com.example.cybersos.security.manual.withBackendUnavailable
import com.example.cybersos.security.manual.withBackendUrlResult
import com.example.cybersos.security.manual.withLocalThreatResult
import com.example.cybersos.urlscanner.analyzer.UrlContentAnalyzer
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
    private val manualDetectionManager = ManualDetectionManager()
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
                val localAnalysis = withContext(Dispatchers.Default) {
                    val featureAnalysis = UrlContentAnalyzer.analyze(url)
                    val localResult = manualDetectionManager.analyzeUrl(url)
                    featureAnalysis.withLocalThreatResult(localResult)
                }
                val backendAttempt = withContext(Dispatchers.IO) {
                    runBackendWithLocalFallback(
                        backendCall = {
                            AnalysisApi(BuildConfig.API_BASE_URL).analyzeUrl(url)
                        },
                        localFallback = { failure ->
                            localAnalysis.withBackendUnavailable(failure)
                        }
                    )
                }
                val analysis = when (backendAttempt) {
                    is BackendAttempt.Remote ->
                        localAnalysis.withBackendUrlResult(backendAttempt.value)
                    is BackendAttempt.LocalFallback -> backendAttempt.value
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

    private companion object {
        const val TAG = "URLScanActivity"
    }
}
