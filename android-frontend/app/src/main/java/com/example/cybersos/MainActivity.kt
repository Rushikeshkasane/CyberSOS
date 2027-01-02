
package com.example.cybersos

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.cybersos.evidencevault.ui.EvidenceVaultDashboardActivity
import com.example.cybersos.urlscanner.ui.URLDashboardActivity

class MainActivity : AppCompatActivity() {

    private val navigationGuard = QrNavigationGuard()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Account security.
        findViewById<View>(R.id.btnAccountSecurity).setOnClickListener {
            startActivity(
                Intent(this, AuthSecurityActivity::class.java)
            )
        }

        // QR security tool.
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolQr),
            iconResource = R.drawable.ic_qr_scan_nav,
            titleResource = R.string.security_tool_qr_title,
            descriptionResource = R.string.security_tool_qr_description,
            actionResource = R.string.security_tool_qr_action
        ) {
            navigationGuard.navigate(
                this,
                Intent(this, QRDashboardActivity::class.java)
            )
        }

        // URL scanner.
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolUrl),
            iconResource = R.drawable.ic_link,
            titleResource = R.string.security_tool_url_title,
            descriptionResource = R.string.security_tool_url_description,
            actionResource = R.string.security_tool_url_action
        ) {
            navigationGuard.navigate(
                this,
                Intent(this, URLDashboardActivity::class.java)
            )
        }

        // Message analyzer.
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolMessage),
            iconResource = R.drawable.ic_email,
            titleResource = R.string.security_tool_message_title,
            descriptionResource = R.string.security_tool_message_description,
            actionResource = R.string.security_tool_message_action
        ) {
            navigationGuard.navigate(
                this,
                Intent(this, MessageAnalyzerActivity::class.java)
            )
        }

        // Evidence Vault.
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolEvidenceVault),
            iconResource = R.drawable.ic_shield_check,
            titleResource = R.string.security_tool_evidence_title,
            descriptionResource = R.string.security_tool_evidence_description,
            actionResource = R.string.security_tool_evidence_action
        ) {
            navigationGuard.navigate(
                this,
                Intent(this, EvidenceVaultDashboardActivity::class.java)
            )
        }
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolBrowserMonitor),
            iconResource = R.drawable.ic_globe_shield,
            titleResource = R.string.browser_monitor_card_title,
            descriptionResource = R.string.browser_monitor_card_subtitle,
            actionResource = R.string.browser_monitor_card_action
        ) {
            navigationGuard.navigate(
                this,
                Intent(this, com.example.cybersos.browsermonitor.BrowserThreatMonitorActivity::class.java)
            )
        }
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolAppScanner),
            iconResource = R.drawable.ic_app_scanner,
            titleResource = R.string.app_scanner_card_title,
            descriptionResource = R.string.app_scanner_card_subtitle,
            actionResource = R.string.app_scanner_card_action
        ) {
            navigationGuard.navigate(
                this,
                Intent(this, com.example.cybersos.appscanner.AppSafetyScannerActivity::class.java)
            )
        }
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolNotificationHistory),
            iconResource = R.drawable.ic_shield_check,
            titleResource = R.string.notification_threat_history_title,
            descriptionResource = R.string.notification_threat_history_description,
            actionResource = R.string.notification_threat_history_action
        ) {
            navigationGuard.navigate(
                this,
                Intent(this, com.example.cybersos.security.automatic.NotificationThreatHistoryActivity::class.java)
            )
        }
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
    }

    private fun bindSecurityToolCard(
        card: View?,
        iconResource: Int,
        titleResource: Int,
        descriptionResource: Int,
        actionResource: Int? = null,
        onClick: () -> Unit
    ) {
        if (card == null) return

        val title = getString(titleResource)
        val description = getString(descriptionResource)

        card.findViewById<ImageView>(R.id.ivSecurityToolIcon)
            ?.setImageResource(iconResource)

        card.findViewById<TextView>(R.id.tvSecurityToolTitle)
            ?.text = title

        card.findViewById<TextView>(R.id.tvSecurityToolDescription)
            ?.text = description

        actionResource?.let { actionRes ->
            card.findViewById<TextView>(R.id.tvSecurityToolAction)
                ?.text = getString(actionRes)
        }

        card.contentDescription = getString(
            R.string.security_tool_accessibility,
            title,
            description
        )

        card.setOnClickListener {
            onClick()
        }
    }
}
