package com.example.cybersos

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private val navigationGuard = QrNavigationGuard()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<View>(R.id.btnAccountSecurity).setOnClickListener {
            startActivity(Intent(this, AuthSecurityActivity::class.java))
        }
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolQr),
            iconResource = R.drawable.ic_qr_scan_nav,
            titleResource = R.string.security_tool_qr_title,
            descriptionResource = R.string.security_tool_qr_description,
            actionResource = R.string.security_tool_qr_action
        ) {
            navigationGuard.navigate(this, Intent(this, QRDashboardActivity::class.java))
        }

        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolUrl),
            iconResource = R.drawable.ic_link,
            titleResource = R.string.security_tool_url_title,
            descriptionResource = R.string.security_tool_url_description,
            actionResource = R.string.security_tool_url_action
        ) {
            navigationGuard.navigate(
                this,
                Intent(this, com.example.cybersos.urlscanner.ui.URLDashboardActivity::class.java)
            )
        }
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolMessage),
            iconResource = R.drawable.ic_email,
            titleResource = R.string.security_tool_message_title,
            descriptionResource = R.string.security_tool_message_description,
            actionResource = R.string.security_tool_message_action
        ) {
            navigationGuard.navigate(this, Intent(this, MessageAnalyzerActivity::class.java))
        }
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolEvidenceVault),
            iconResource = R.drawable.ic_ev_vault_nav,
            titleResource = R.string.ev_tool_card_title,
            descriptionResource = R.string.ev_dashboard_subtitle,
            actionResource = R.string.ev_tool_card_action
        ) {
            navigationGuard.navigate(
                this,
                Intent(this, com.example.cybersos.evidencevault.ui.EvidenceVaultDashboardActivity::class.java)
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
        card.findViewById<TextView>(R.id.tvSecurityToolTitle)?.text = title
        card.findViewById<TextView>(R.id.tvSecurityToolDescription)?.text = description
        actionResource?.let { actionRes ->
            card.findViewById<TextView>(R.id.tvSecurityToolAction)?.text = getString(actionRes)
        }
        card.contentDescription = getString(
            R.string.security_tool_accessibility,
            title,
            description
        )
        card.setOnClickListener { onClick() }
    }
}
