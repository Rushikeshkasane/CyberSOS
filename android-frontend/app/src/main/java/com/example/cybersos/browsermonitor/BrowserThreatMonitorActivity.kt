package com.example.cybersos.browsermonitor

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BrowserThreatMonitorActivity : AppCompatActivity() {

    private lateinit var repository: BrowserThreatRepository

    private lateinit var statusIconWrap: View
    private lateinit var ivStatusIcon: ImageView
    private lateinit var activeDot: View
    private lateinit var tvStatus: TextView
    private lateinit var tvStatusDesc: TextView
    private lateinit var tvVpnPermission: TextView
    private lateinit var tvError: TextView
    private lateinit var btnAction: AppCompatButton

    private lateinit var tvStatAnalyzed: TextView
    private lateinit var tvStatSuspicious: TextView
    private lateinit var tvStatHighRisk: TextView

    private lateinit var tvRecentEmpty: TextView
    private lateinit var layoutRecent: LinearLayout

    private lateinit var ivPrivacyExpand: ImageView
    private lateinit var tvPrivacyDetails: TextView
    private var privacyExpanded = false
    private var pulseAnimator: ObjectAnimator? = null
    private var currentStatus: BrowserMonitorStatus = BrowserMonitorStatus.STOPPED

    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpnService()
        } else {
            updateVpnPermissionLabel()
            Toast.makeText(this, R.string.browser_monitor_consent_denied, Toast.LENGTH_SHORT).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        proceedToVpnConsent()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_NO
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser_threat_monitor)
        applyLightSystemBars()

        repository = BrowserThreatRepository.getInstance(applicationContext)

        findViewById<ImageButton>(R.id.btnBrowserMonitorBack).setOnClickListener { finish() }
        statusIconWrap = findViewById(R.id.layoutStatusIconWrap)
        ivStatusIcon = findViewById(R.id.ivBrowserMonitorStatusIcon)
        activeDot = findViewById(R.id.viewBrowserMonitorActiveDot)
        tvStatus = findViewById(R.id.tvBrowserMonitorStatus)
        tvStatusDesc = findViewById(R.id.tvBrowserMonitorStatusDesc)
        tvVpnPermission = findViewById(R.id.tvBrowserMonitorVpnPermission)
        tvError = findViewById(R.id.tvBrowserMonitorError)
        btnAction = findViewById(R.id.btnBrowserMonitorAction)

        tvStatAnalyzed = findViewById(R.id.tvStatAnalyzed)
        tvStatSuspicious = findViewById(R.id.tvStatSuspicious)
        tvStatHighRisk = findViewById(R.id.tvStatHighRisk)

        tvRecentEmpty = findViewById(R.id.tvBrowserMonitorRecentEmpty)
        layoutRecent = findViewById(R.id.layoutBrowserMonitorRecent)

        ivPrivacyExpand = findViewById(R.id.ivPrivacyExpand)
        tvPrivacyDetails = findViewById(R.id.tvPrivacyDetails)
        findViewById<View>(R.id.layoutPrivacyToggle).setOnClickListener { togglePrivacySection() }

        btnAction.setOnClickListener {
            when (currentStatus) {
                BrowserMonitorStatus.ACTIVE -> stopVpnService()
                BrowserMonitorStatus.STARTING, BrowserMonitorStatus.STOPPING -> Unit
                else -> requestMonitoringStart()
            }
        }

        findViewById<TextView>(R.id.tvBrowserMonitorViewHistory).setOnClickListener {
            startActivity(Intent(this, BrowserThreatHistoryActivity::class.java))
        }

        lifecycleScope.launch {
            BrowserMonitorState.state.collectLatest { snapshot ->
                renderMonitorState(snapshot)
                if (snapshot.isActive) {
                    refreshStatsAndRecent()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateVpnPermissionLabel()
        refreshStatsAndRecent()
    }

    override fun onDestroy() {
        stopActivePulse()
        super.onDestroy()
    }

    private fun applyLightSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
    }

    private fun togglePrivacySection() {
        privacyExpanded = !privacyExpanded
        tvPrivacyDetails.visibility = if (privacyExpanded) View.VISIBLE else View.GONE
        ivPrivacyExpand.animate()
            .rotation(if (privacyExpanded) 180f else 0f)
            .setDuration(180L)
            .start()
    }

    private fun requestMonitoringStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        proceedToVpnConsent()
    }

    private fun proceedToVpnConsent() {
        val consentIntent = VpnService.prepare(this)
        if (consentIntent != null) {
            vpnConsentLauncher.launch(consentIntent)
        } else {
            startVpnService()
        }
    }

    private fun startVpnService() {
        updateVpnPermissionLabel()
        val intent = Intent(this, BrowserThreatVpnService::class.java).apply {
            action = BrowserMonitorConfig.ACTION_START
            putExtra(
                BrowserMonitorConfig.KEY_UPSTREAM_DNS,
                BrowserMonitorConfig.DEFAULT_PRIMARY_UPSTREAM_DNS
            )
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopVpnService() {
        val intent = Intent(this, BrowserThreatVpnService::class.java).apply {
            action = BrowserMonitorConfig.ACTION_STOP
        }
        startService(intent)
    }

    private fun updateVpnPermissionLabel() {
        val granted = VpnService.prepare(this) == null
        tvVpnPermission.setText(
            if (granted) R.string.browser_monitor_vpn_granted else R.string.browser_monitor_vpn_needed
        )
    }

    private fun renderMonitorState(snapshot: BrowserMonitorSnapshot) {
        currentStatus = snapshot.status

        val style = when (snapshot.status) {
            BrowserMonitorStatus.ACTIVE -> StatusStyle(
                titleRes = R.string.browser_monitor_status_active,
                descRes = R.string.browser_monitor_status_desc_active,
                fgRes = R.color.bm_safe,
                bgRes = R.color.bm_safe_bg,
                iconRes = R.drawable.ic_shield_check,
                buttonTextRes = R.string.browser_monitor_action_stop,
                buttonBgRes = R.drawable.bm_btn_stop_bg,
                buttonEnabled = true,
                showActiveDot = true
            )
            BrowserMonitorStatus.STARTING -> StatusStyle(
                titleRes = R.string.browser_monitor_status_starting,
                descRes = R.string.browser_monitor_status_desc_starting,
                fgRes = R.color.bm_accent,
                bgRes = R.color.bm_accent_soft,
                iconRes = R.drawable.ic_shield,
                buttonTextRes = R.string.browser_monitor_status_starting,
                buttonBgRes = R.drawable.bm_btn_primary_bg,
                buttonEnabled = false,
                showActiveDot = false
            )
            BrowserMonitorStatus.STOPPING -> StatusStyle(
                titleRes = R.string.browser_monitor_status_stopping,
                descRes = R.string.browser_monitor_status_desc_stopping,
                fgRes = R.color.bm_suspicious,
                bgRes = R.color.bm_suspicious_bg,
                iconRes = R.drawable.ic_shield_unknown,
                buttonTextRes = R.string.browser_monitor_status_stopping,
                buttonBgRes = R.drawable.bm_btn_primary_bg,
                buttonEnabled = false,
                showActiveDot = false
            )
            BrowserMonitorStatus.REVOKED -> StatusStyle(
                titleRes = R.string.browser_monitor_status_revoked,
                descRes = R.string.browser_monitor_status_desc_revoked,
                fgRes = R.color.bm_high_risk,
                bgRes = R.color.bm_high_risk_bg,
                iconRes = R.drawable.ic_shield_warning,
                buttonTextRes = R.string.browser_monitor_action_start,
                buttonBgRes = R.drawable.bm_btn_primary_bg,
                buttonEnabled = true,
                showActiveDot = false
            )
            BrowserMonitorStatus.ERROR -> StatusStyle(
                titleRes = R.string.browser_monitor_status_error,
                descRes = R.string.browser_monitor_status_desc_error,
                fgRes = R.color.bm_high_risk,
                bgRes = R.color.bm_high_risk_bg,
                iconRes = R.drawable.ic_shield_warning,
                buttonTextRes = R.string.browser_monitor_action_start,
                buttonBgRes = R.drawable.bm_btn_primary_bg,
                buttonEnabled = true,
                showActiveDot = false
            )
            BrowserMonitorStatus.STOPPED -> StatusStyle(
                titleRes = R.string.browser_monitor_status_stopped,
                descRes = R.string.browser_monitor_status_desc_off,
                fgRes = R.color.bm_text_secondary,
                bgRes = R.color.bm_unknown_bg,
                iconRes = R.drawable.ic_shield,
                buttonTextRes = R.string.browser_monitor_action_start,
                buttonBgRes = R.drawable.bm_btn_primary_bg,
                buttonEnabled = true,
                showActiveDot = false
            )
        }

        val fgColor = getColor(style.fgRes)
        val bgColor = getColor(style.bgRes)
        tvStatus.setText(style.titleRes)
        tvStatus.setTextColor(
            if (snapshot.status == BrowserMonitorStatus.STOPPED) getColor(R.color.bm_text_primary) else fgColor
        )
        tvStatusDesc.setText(style.descRes)

        statusIconWrap.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(bgColor)
        }
        ivStatusIcon.setImageResource(style.iconRes)
        ivStatusIcon.imageTintList = ColorStateList.valueOf(fgColor)

        if (style.showActiveDot) {
            activeDot.visibility = View.VISIBLE
            startActivePulse()
        } else {
            stopActivePulse()
            activeDot.visibility = View.GONE
        }

        if (!snapshot.lastError.isNullOrBlank() &&
            (snapshot.status == BrowserMonitorStatus.ERROR || snapshot.status == BrowserMonitorStatus.REVOKED)
        ) {
            tvError.text = snapshot.lastError
            tvError.visibility = View.VISIBLE
        } else {
            tvError.visibility = View.GONE
        }

        btnAction.setBackgroundResource(style.buttonBgRes)
        btnAction.setText(style.buttonTextRes)
        btnAction.isEnabled = style.buttonEnabled
        btnAction.setTextColor(
            getColor(if (style.buttonEnabled) R.color.white else R.color.bm_disabled_text)
        )
    }

    private fun startActivePulse() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ObjectAnimator.ofFloat(activeDot, View.ALPHA, 1f, 0.35f).apply {
            duration = 1100L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopActivePulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        activeDot.alpha = 1f
    }

    private fun refreshStatsAndRecent() {
        lifecycleScope.launch {
            try {
                val stats = repository.getStats()
                tvStatAnalyzed.text = stats.totalAnalyzed.toString()
                tvStatSuspicious.text = stats.suspiciousCount.toString()
                tvStatHighRisk.text = stats.highRiskCount.toString()

                val recent = repository.getRecent(5)
                layoutRecent.removeAllViews()
                if (recent.isEmpty()) {
                    tvRecentEmpty.visibility = View.VISIBLE
                    layoutRecent.visibility = View.GONE
                } else {
                    tvRecentEmpty.visibility = View.GONE
                    layoutRecent.visibility = View.VISIBLE
                    val inflater = LayoutInflater.from(this@BrowserThreatMonitorActivity)
                    recent.forEach { entity ->
                        layoutRecent.addView(createThreatItemView(inflater, entity))
                    }
                }
            } catch (_: Exception) {
                tvRecentEmpty.setText(R.string.browser_monitor_history_error)
                tvRecentEmpty.visibility = View.VISIBLE
                layoutRecent.visibility = View.GONE
            }
        }
    }

    private fun createThreatItemView(
        inflater: LayoutInflater,
        entity: BrowserDomainThreatEntity
    ): View {
        val item = inflater.inflate(R.layout.item_browser_domain_threat, layoutRecent, false)
        val result = entity.toAnalysisResult()

        item.findViewById<TextView>(R.id.tvBrowserDomainName).text = entity.domain
        item.findViewById<TextView>(R.id.tvBrowserDomainMeta).text =
            getString(
                R.string.browser_monitor_item_meta_format,
                SHORT_DATE_FORMAT.format(Date(entity.timestampMillis))
            )

        bindRiskVisuals(
            iconWrap = item.findViewById(R.id.layoutBrowserDomainIconWrap),
            icon = item.findViewById(R.id.ivBrowserDomainIcon),
            badge = item.findViewById(R.id.tvBrowserDomainBadge),
            level = result.riskLevel
        )

        item.setOnClickListener {
            startActivity(
                Intent(this, BrowserThreatResultActivity::class.java).apply {
                    putExtra(BrowserMonitorConfig.EXTRA_THREAT_ID, entity.id)
                }
            )
        }
        return item
    }

    private fun bindRiskVisuals(
        iconWrap: View,
        icon: ImageView,
        badge: TextView,
        level: DomainRiskLevel
    ) {
        val (iconRes, fgRes, bgRes) = when (level) {
            DomainRiskLevel.HIGH_RISK ->
                Triple(R.drawable.ic_shield_warning, R.color.bm_high_risk, R.color.bm_high_risk_bg)
            DomainRiskLevel.SUSPICIOUS ->
                Triple(R.drawable.ic_shield_warning, R.color.bm_suspicious, R.color.bm_suspicious_bg)
            DomainRiskLevel.SAFE ->
                Triple(R.drawable.ic_shield_check, R.color.bm_safe, R.color.bm_safe_bg)
            DomainRiskLevel.UNKNOWN ->
                Triple(R.drawable.ic_shield_unknown, R.color.bm_unknown, R.color.bm_unknown_bg)
        }
        val fg = getColor(fgRes)
        val bg = getColor(bgRes)
        iconWrap.background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(bg)
        }
        icon.setImageResource(iconRes)
        icon.imageTintList = ColorStateList.valueOf(fg)
        badge.text = level.displayLabel.uppercase(Locale.ROOT)
        badge.setTextColor(fg)
        badge.backgroundTintList = ColorStateList.valueOf(bg)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private data class StatusStyle(
        val titleRes: Int,
        val descRes: Int,
        val fgRes: Int,
        val bgRes: Int,
        val iconRes: Int,
        val buttonTextRes: Int,
        val buttonBgRes: Int,
        val buttonEnabled: Boolean,
        val showActiveDot: Boolean
    )

    private companion object {
        val SHORT_DATE_FORMAT get() = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
    }
}
