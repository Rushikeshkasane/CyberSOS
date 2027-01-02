package com.example.cybersos.appscanner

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

class AppScanResultActivity : AppCompatActivity() {

    private lateinit var repository: AppScanRepository
    private var scanId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_NO
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_scan_result)
        applyLightSystemBars()

        repository = AppScanRepository.getInstance(applicationContext)
        scanId = intent.getStringExtra(AppSafetyScannerActivity.EXTRA_SCAN_ID)

        findViewById<ImageButton>(R.id.btnAppResultBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnAppResultDelete).setOnClickListener { confirmDelete() }

        loadResult()
    }

    private fun applyLightSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
    }

    private fun loadResult() {
        val id = scanId
        val notFound = findViewById<View>(R.id.layoutAppResultNotFound)
        val content = findViewById<View>(R.id.layoutAppResultContent)
        val deleteBtn = findViewById<ImageButton>(R.id.btnAppResultDelete)

        if (id.isNullOrBlank()) {
            content.visibility = View.GONE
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
                content.visibility = View.GONE
                deleteBtn.visibility = View.GONE
                notFound.visibility = View.VISIBLE
                return@launch
            }

            notFound.visibility = View.GONE
            content.visibility = View.VISIBLE
            deleteBtn.visibility = View.VISIBLE
            renderResult(entity.toScanResult())
        }
    }

    private fun renderResult(result: AppScanResult) {
        val iconView = findViewById<ImageView>(R.id.ivAppResultIcon)
        if (result.scanType == AppScanType.INSTALLED_APP) {
            val icon = try {
                packageManager.getApplicationIcon(result.packageName)
            } catch (_: Exception) {
                null
            }
            if (icon != null) {
                iconView.setImageDrawable(icon)
            } else {
                iconView.setImageResource(R.drawable.ic_app_scanner)
            }
        } else {
            iconView.setImageResource(R.drawable.ic_app_scanner)
        }

        findViewById<TextView>(R.id.tvAppResultName).text = result.appName
        findViewById<TextView>(R.id.tvAppResultPackage).text = result.packageName

        val versionText = when {
            !result.versionName.isNullOrBlank() && result.versionCode != null ->
                getString(R.string.app_scanner_version_full, result.versionName, result.versionCode)
            !result.versionName.isNullOrBlank() ->
                getString(R.string.app_scanner_version_name_only, result.versionName)
            result.versionCode != null ->
                getString(R.string.app_scanner_version_code_only, result.versionCode)
            else -> getString(R.string.app_scanner_version_unavailable)
        }
        findViewById<TextView>(R.id.tvAppResultMeta).text =
            getString(R.string.app_scanner_result_meta_format, versionText, result.scanType.displayLabel)

        val style = when (result.riskLevel) {
            AppRiskLevel.HIGH_RISK -> RiskVisual(
                R.drawable.ic_shield_warning,
                R.color.bm_high_risk,
                R.color.bm_high_risk_bg,
                R.color.bm_high_risk_border
            )
            AppRiskLevel.SUSPICIOUS -> RiskVisual(
                R.drawable.ic_shield_warning,
                R.color.bm_suspicious,
                R.color.bm_suspicious_bg,
                R.color.bm_suspicious_border
            )
            AppRiskLevel.SAFE -> RiskVisual(
                R.drawable.ic_shield_check,
                R.color.bm_safe,
                R.color.bm_safe_bg,
                R.color.bm_safe_border
            )
            AppRiskLevel.UNKNOWN -> RiskVisual(
                R.drawable.ic_shield_unknown,
                R.color.bm_unknown,
                R.color.bm_unknown_bg,
                R.color.bm_unknown_border
            )
        }
        val fg = getColor(style.fgRes)
        findViewById<View>(R.id.layoutAppResultRiskBanner).background =
            GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(getColor(style.bgRes))
                setStroke(dp(1), getColor(style.borderRes))
            }
        findViewById<ImageView>(R.id.ivAppResultShield).apply {
            setImageResource(style.iconRes)
            imageTintList = ColorStateList.valueOf(fg)
        }
        findViewById<TextView>(R.id.tvAppResultRiskLabel).apply {
            text = result.riskLevel.displayLabel.uppercase(Locale.ROOT)
            setTextColor(fg)
        }
        val scorePart = result.riskScore?.let {
            getString(R.string.app_scanner_score_format, it)
        } ?: getString(R.string.app_scanner_score_unavailable)
        findViewById<TextView>(R.id.tvAppResultScoreStatus).text =
            getString(R.string.app_scanner_status_score_format, result.analysisStatus.displayLabel, scorePart)

        findViewById<TextView>(R.id.tvAppResultTimestamp).text = getString(
            R.string.app_scanner_result_scanned_at,
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(result.scannedAtMillis))
        )

        val permSummaryText = if (result.scanType == AppScanType.IMPORTED_APK) {
            getString(
                R.string.app_scanner_perm_summary_apk,
                result.declaredSensitivePermissions.size
            )
        } else {
            getString(
                R.string.app_scanner_perm_summary_installed,
                result.declaredSensitivePermissions.size,
                result.grantedSensitivePermissions.size
            )
        }
        findViewById<TextView>(R.id.tvAppResultPermissionSummary).text = permSummaryText

        // Findings
        val noFindings = findViewById<TextView>(R.id.tvAppResultNoFindings)
        val findingsContainer = findViewById<LinearLayout>(R.id.layoutAppResultFindings)
        findingsContainer.removeAllViews()
        if (result.findings.isEmpty()) {
            noFindings.visibility = View.VISIBLE
        } else {
            noFindings.visibility = View.GONE
            result.findings.forEach { finding ->
                findingsContainer.addView(buildFindingCard(finding))
            }
        }

        // Recommendations
        val recsContainer = findViewById<LinearLayout>(R.id.layoutAppResultRecommendations)
        recsContainer.removeAllViews()
        result.recommendations.forEach { rec ->
            recsContainer.addView(
                TextView(this).apply {
                    text = getString(R.string.browser_monitor_bullet_format, rec)
                    setTextColor(getColor(R.color.bm_text_primary))
                    textSize = 13f
                    setLineSpacing(3f, 1f)
                    setPadding(0, dp(3), 0, dp(3))
                }
            )
        }
    }

    private fun buildFindingCard(finding: AppFinding): View {
        val severityColor = when (finding.severity) {
            FindingSeverity.HIGH -> getColor(R.color.bm_high_risk)
            FindingSeverity.MEDIUM -> getColor(R.color.bm_suspicious)
            FindingSeverity.LOW -> getColor(R.color.bm_accent)
            FindingSeverity.INFO -> getColor(R.color.bm_unknown)
        }
        val severityBg = when (finding.severity) {
            FindingSeverity.HIGH -> getColor(R.color.bm_high_risk_bg)
            FindingSeverity.MEDIUM -> getColor(R.color.bm_suspicious_bg)
            FindingSeverity.LOW -> getColor(R.color.bm_accent_soft)
            FindingSeverity.INFO -> getColor(R.color.bm_unknown_bg)
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(getColor(R.color.bm_surface))
                setStroke(dp(1), getColor(R.color.bm_border))
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }

            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(
                        TextView(context).apply {
                            text = finding.title
                            setTextColor(getColor(R.color.bm_text_primary))
                            textSize = 14f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            layoutParams = LinearLayout.LayoutParams(
                                0,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                1f
                            ).apply { marginEnd = dp(8) }
                        }
                    )
                    addView(
                        TextView(context).apply {
                            text = finding.severity.displayLabel.uppercase(Locale.ROOT)
                            setTextColor(severityColor)
                            textSize = 10f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            background = GradientDrawable().apply {
                                cornerRadius = dp(6).toFloat()
                                setColor(severityBg)
                            }
                            setPadding(dp(8), dp(3), dp(8), dp(3))
                        }
                    )
                }
            )

            if (finding.indicator.isNotBlank()) {
                addView(
                    TextView(context).apply {
                        text = finding.indicator
                        setTextColor(getColor(R.color.bm_accent))
                        textSize = 12f
                        setPadding(0, dp(4), 0, 0)
                    }
                )
            }

            addView(
                TextView(context).apply {
                    text = finding.explanation
                    setTextColor(getColor(R.color.bm_text_secondary))
                    textSize = 13f
                    setLineSpacing(3f, 1f)
                    setPadding(0, dp(6), 0, 0)
                }
            )

            if (finding.recommendation.isNotBlank()) {
                addView(
                    TextView(context).apply {
                        text = getString(R.string.app_scanner_finding_tip, finding.recommendation)
                        setTextColor(getColor(R.color.bm_text_primary))
                        textSize = 12f
                        setPadding(0, dp(6), 0, 0)
                    }
                )
            }
        }
    }

    private fun confirmDelete() {
        val id = scanId ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.app_scanner_delete_title)
            .setMessage(R.string.app_scanner_delete_message)
            .setNegativeButton(R.string.url_history_clear_cancel, null)
            .setPositiveButton(R.string.app_scanner_delete_confirm) { _, _ ->
                lifecycleScope.launch {
                    repository.deleteById(id)
                    finish()
                }
            }
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private data class RiskVisual(
        val iconRes: Int,
        val fgRes: Int,
        val bgRes: Int,
        val borderRes: Int
    )
}
