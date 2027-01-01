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
            descriptionResource = R.string.security_tool_qr_description
        ) {
            navigationGuard.navigate(this, Intent(this, QRDashboardActivity::class.java))
        }
        bindSecurityToolCard(
            card = findViewById(R.id.cardSecurityToolUrl),
            iconResource = R.drawable.ic_link,
            titleResource = R.string.security_tool_url_title,
            descriptionResource = R.string.security_tool_url_description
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
            descriptionResource = R.string.security_tool_message_description
        ) {
            navigationGuard.navigate(this, Intent(this, MessageAnalyzerActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
    }

    private fun bindSecurityToolCard(
        card: View,
        iconResource: Int,
        titleResource: Int,
        descriptionResource: Int,
        onClick: () -> Unit
    ) {
        val title = getString(titleResource)
        val description = getString(descriptionResource)
        card.findViewById<ImageView>(R.id.ivSecurityToolIcon)
            .setImageResource(iconResource)
        card.findViewById<TextView>(R.id.tvSecurityToolTitle).text = title
        card.findViewById<TextView>(R.id.tvSecurityToolDescription).text = description
        card.contentDescription = getString(
            R.string.security_tool_accessibility,
            title,
            description
        )
        card.setOnClickListener { onClick() }
    }
}
