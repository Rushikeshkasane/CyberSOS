package com.example.cybersos

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class QRDashboardActivity : AppCompatActivity() {

    private val navigationGuard = QrNavigationGuard()
    private lateinit var repository: QrScanHistoryRepository
    private lateinit var loading: View
    private lateinit var errorMessage: TextView
    private lateinit var retryButton: AppCompatButton
    private lateinit var dashboardContent: View
    private lateinit var recentContainer: LinearLayout
    private lateinit var recentEmptyState: View
    private lateinit var donutView: QrRiskDonutView

    private val historyObserver = QrHistoryObserver(::onHistoryStateChanged)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_dashboard)

        repository = QrScanHistoryRepository.getInstance(applicationContext)
        loading = findViewById(R.id.qrDashboardLoadingContainer)
        errorMessage = findViewById(R.id.tvQrDashboardError)
        retryButton = findViewById(R.id.btnQrDashboardRetry)
        dashboardContent = findViewById(R.id.qrDashboardContent)
        recentContainer = findViewById(R.id.qrDashboardRecentList)
        recentEmptyState = findViewById(R.id.qrDashboardRecentEmpty)
        donutView = findViewById(R.id.qrRiskDonut)

        findViewById<ImageButton>(R.id.btnQrDashboardBack).setOnClickListener { finish() }
        retryButton.setOnClickListener { repository.refresh() }
        findViewById<AppCompatButton>(R.id.btnQrDashboardScan).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, QRScannerActivity::class.java))
        }
        findViewById<AppCompatButton>(R.id.btnQrDashboardHistory).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, QRHistoryActivity::class.java))
        }
        findViewById<AppCompatButton>(R.id.btnQrDashboardSettings).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, QRScannerSettingsActivity::class.java))
        }
        findViewById<TextView>(R.id.btnQrDashboardViewAll).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, QRHistoryActivity::class.java))
        }
        findViewById<AppCompatButton>(R.id.btnQrDashboardEmptyScan).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, QRScannerActivity::class.java))
        }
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

    private fun onHistoryStateChanged(state: QrHistoryState) {
        loading.visibility = if (state.isLoading) View.VISIBLE else View.GONE
        errorMessage.visibility = if (state.hasError) View.VISIBLE else View.GONE
        retryButton.visibility = if (state.hasError) View.VISIBLE else View.GONE
        dashboardContent.visibility =
            if (state.isLoading || state.hasError) View.GONE else View.VISIBLE
        if (!state.isLoading && !state.hasError) renderDashboard(state.entries)
    }

    private fun renderDashboard(entries: List<QrHistoryEntry>) {
        val total = entries.size
        val lowCount = entries.count { it.analysis.riskAssessment.level == QrRiskLevel.LOW }
        val mediumCount = entries.count { it.analysis.riskAssessment.level == QrRiskLevel.MEDIUM }
        val highCount = entries.count { it.analysis.riskAssessment.level == QrRiskLevel.HIGH }

        findViewById<TextView>(R.id.tvQrDashboardTotal).text = total.toString()
        findViewById<TextView>(R.id.tvQrDashboardLow).text = lowCount.toString()
        findViewById<TextView>(R.id.tvQrDashboardMedium).text = mediumCount.toString()
        findViewById<TextView>(R.id.tvQrDashboardHigh).text = highCount.toString()
        donutView.setCounts(lowCount, mediumCount, highCount)
        findViewById<View>(R.id.tvQrDashboardZeroChartMessage).visibility =
            if (total == 0) View.VISIBLE else View.GONE
        donutView.contentDescription = getString(
            R.string.qr_dashboard_chart_description,
            lowCount,
            percentage(lowCount, total),
            mediumCount,
            percentage(mediumCount, total),
            highCount,
            percentage(highCount, total)
        )
        bindRiskLegend(
            R.id.tvQrDashboardLowLegend,
            R.string.qr_dashboard_risk_count_percent,
            lowCount,
            total
        )
        bindRiskLegend(
            R.id.tvQrDashboardMediumLegend,
            R.string.qr_dashboard_risk_count_percent,
            mediumCount,
            total
        )
        bindRiskLegend(
            R.id.tvQrDashboardHighLegend,
            R.string.qr_dashboard_risk_count_percent,
            highCount,
            total
        )

        recentContainer.removeAllViews()
        recentEmptyState.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.qrDashboardRecentList).visibility =
            if (entries.isEmpty()) View.GONE else View.VISIBLE
        entries.take(RECENT_ENTRY_LIMIT).forEach { entry ->
            recentContainer.addView(createRecentItem(entry))
        }
    }

    private fun bindRiskLegend(
        viewId: Int,
        formatId: Int,
        riskCount: Int,
        total: Int
    ) {
        findViewById<TextView>(viewId).text = getString(
            formatId,
            riskCount,
            percentage(riskCount, total)
        )
    }

    private fun createRecentItem(entry: QrHistoryEntry): View {
        val item = LayoutInflater.from(this)
            .inflate(R.layout.item_qr_dashboard_recent, recentContainer, false)
        val analysis = entry.analysis
        val risk = analysis.riskAssessment
        val riskColor = when (risk.level) {
            QrRiskLevel.LOW -> R.color.risk_low
            QrRiskLevel.MEDIUM -> R.color.risk_medium
            QrRiskLevel.HIGH -> R.color.risk_high
        }
        val riskBackground = when (risk.level) {
            QrRiskLevel.LOW -> R.color.risk_low_bg
            QrRiskLevel.MEDIUM -> R.color.risk_medium_bg
            QrRiskLevel.HIGH -> R.color.risk_high_bg
        }
        val title = when (analysis.payloadType) {
            QrContentType.URL -> analysis.extractedDomain
                ?: analysis.originalPayload.lineSequence().firstOrNull().orEmpty()
            QrContentType.UPI -> analysis.upiDetails?.payeeAddress
                ?: analysis.originalPayload.lineSequence().firstOrNull().orEmpty()
            QrContentType.TEXT, QrContentType.OTHER ->
                analysis.originalPayload.lineSequence().firstOrNull().orEmpty()
        }

        item.findViewById<TextView>(R.id.tvQrDashboardRecentTitle).text =
            title.ifBlank { getString(R.string.qr_not_available) }
        item.findViewById<TextView>(R.id.tvQrDashboardRecentMeta).text = getString(
            R.string.qr_dashboard_recent_meta,
            analysis.payloadType.name,
            recentDateFormat.format(Date(entry.scannedAtMillis))
        )
        item.findViewById<TextView>(R.id.tvQrDashboardRecentRisk).apply {
            text = getString(
                R.string.qr_dashboard_recent_risk,
                risk.level.name,
                risk.score
            )
            setTextColor(getColor(riskColor))
            backgroundTintList = ColorStateList.valueOf(getColor(riskBackground))
        }
        item.setOnClickListener {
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
        return item
    }

    private fun percentage(value: Int, total: Int): Int =
        if (total == 0) 0 else (value * 100f / total).roundToInt()

    private companion object {
        const val RECENT_ENTRY_LIMIT = 5
        val recentDateFormat = SimpleDateFormat("MMM d · h:mm a", Locale.getDefault())
    }
}
