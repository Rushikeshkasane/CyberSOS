package com.example.cybersos.browsermonitor

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class BrowserThreatResultActivity : AppCompatActivity() {

    private lateinit var repository: BrowserThreatRepository
    private var threatId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_NO
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser_threat_result)
        applyLightSystemBars()

        repository = BrowserThreatRepository.getInstance(applicationContext)
        threatId = intent.getStringExtra(BrowserMonitorConfig.EXTRA_THREAT_ID)

        findViewById<ImageButton>(R.id.btnBrowserResultBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnBrowserResultDelete).setOnClickListener { confirmDelete() }

        loadResult()
    }

    private fun applyLightSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
    }

    private fun loadResult() {
        val id = threatId
        val notFound = findViewById<View>(R.id.layoutBrowserResultNotFound)
        val card = findViewById<View>(R.id.layoutBrowserResultCard)
        val deleteBtn = findViewById<ImageButton>(R.id.btnBrowserResultDelete)

        if (id.isNullOrBlank()) {
            card.visibility = View.GONE
            deleteBtn.visibility = View.GONE
            notFound.visibility = View.VISIBLE
            return
        }

        lifecycleScope.launch {
            val entity = try {
                repository.getById(id)
            } catch (_: Exception) {
                null
            }
            if (entity == null) {
                card.visibility = View.GONE
                deleteBtn.visibility = View.GONE
                notFound.visibility = View.VISIBLE
                return@launch
            }

            notFound.visibility = View.GONE
            card.visibility = View.VISIBLE
            deleteBtn.visibility = View.VISIBLE
            renderEntity(entity)
        }
    }

    private fun renderEntity(entity: BrowserDomainThreatEntity) {
        val result = entity.toAnalysisResult()

        // 1. Domain name
        findViewById<TextView>(R.id.tvBrowserResultDomain).text = result.domain

        // 2. Large risk status banner
        val (iconRes, fgRes, bgRes, borderRes) = when (result.riskLevel) {
            DomainRiskLevel.HIGH_RISK -> RiskStyle(
                R.drawable.ic_shield_warning,
                R.color.bm_high_risk,
                R.color.bm_high_risk_bg,
                R.color.bm_high_risk_border
            )
            DomainRiskLevel.SUSPICIOUS -> RiskStyle(
                R.drawable.ic_shield_warning,
                R.color.bm_suspicious,
                R.color.bm_suspicious_bg,
                R.color.bm_suspicious_border
            )
            DomainRiskLevel.SAFE -> RiskStyle(
                R.drawable.ic_shield_check,
                R.color.bm_safe,
                R.color.bm_safe_bg,
                R.color.bm_safe_border
            )
            DomainRiskLevel.UNKNOWN -> RiskStyle(
                R.drawable.ic_shield_unknown,
                R.color.bm_unknown,
                R.color.bm_unknown_bg,
                R.color.bm_unknown_border
            )
        }
        val fg = getColor(fgRes)
        findViewById<View>(R.id.layoutBrowserResultRiskBanner).background =
            GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(getColor(bgRes))
                setStroke(dp(1), getColor(borderRes))
            }
        findViewById<ImageView>(R.id.ivBrowserResultShield).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(fg)
        }
        findViewById<TextView>(R.id.tvBrowserResultRiskLabel).apply {
            text = result.riskLevel.displayLabel.uppercase(Locale.ROOT)
            setTextColor(fg)
        }

        // 3. Analysis source
        findViewById<TextView>(R.id.tvBrowserResultSource).text = result.analysisSource.displayLabel
        findViewById<TextView>(R.id.tvBrowserResultSourceNote).setText(
            if (result.analysisSource == DomainAnalysisSource.LOCAL_RULE_BASED) {
                R.string.browser_monitor_result_source_local_note
            } else {
                R.string.browser_monitor_result_source_intel_note
            }
        )

        // 4. Detection reasons (only actual reasons from DomainThreatAnalyzer)
        val reasonsContainer = findViewById<LinearLayout>(R.id.layoutBrowserResultReasons)
        reasonsContainer.removeAllViews()
        val displayReasons = result.reasons.ifEmpty {
            listOf(getString(R.string.browser_monitor_result_no_reasons))
        }
        displayReasons.forEach { reason ->
            reasonsContainer.addView(
                TextView(this).apply {
                    text = getString(R.string.browser_monitor_bullet_format, reason)
                    setTextColor(getColor(R.color.bm_text_secondary))
                    textSize = 14f
                    setLineSpacing(4f, 1f)
                    setPadding(0, dp(3), 0, dp(3))
                }
            )
        }

        // 5. Recommended action
        findViewById<TextView>(R.id.tvBrowserResultRecommendation).text = result.recommendedAction

        // 6. Analysis timestamp
        findViewById<TextView>(R.id.tvBrowserResultTimestamp).text =
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(entity.timestampMillis))

        val typeLabel = when (entity.queryType) {
            BrowserMonitorConfig.DNS_TYPE_A -> getString(R.string.browser_monitor_query_type_a)
            BrowserMonitorConfig.DNS_TYPE_AAAA -> getString(R.string.browser_monitor_query_type_aaaa)
            else -> getString(R.string.browser_monitor_query_type_other, entity.queryType)
        }
        findViewById<TextView>(R.id.tvBrowserResultQueryMeta).text =
            getString(R.string.browser_monitor_result_query_meta, typeLabel, entity.hitCount)
    }

    private fun confirmDelete() {
        val id = threatId ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.browser_monitor_delete_title)
            .setMessage(R.string.browser_monitor_delete_message)
            .setNegativeButton(R.string.url_history_clear_cancel, null)
            .setPositiveButton(R.string.browser_monitor_delete_confirm) { _, _ ->
                lifecycleScope.launch {
                    repository.deleteById(id)
                    finish()
                }
            }
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private data class RiskStyle(
        val iconRes: Int,
        val fgRes: Int,
        val bgRes: Int,
        val borderRes: Int
    )
}
