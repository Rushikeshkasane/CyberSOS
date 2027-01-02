package com.example.cybersos.security.automatic

import android.content.Intent
import android.os.Bundle
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import com.example.cybersos.security.engine.ThreatLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotificationThreatDetailActivity : QrThemeActivity() {

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var repository: NotificationThreatRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_notification_threat_detail)

        repository = NotificationThreatRepository.getInstance(applicationContext)

        val threatId = intent.getStringExtra("threat_id")

        findViewById<ImageButton>(R.id.btnDetailBack).setOnClickListener { finish() }
        findViewById<AppCompatButton>(R.id.btnViewHistory).setOnClickListener {
            startActivity(Intent(this, NotificationThreatHistoryActivity::class.java))
            finish()
        }

        loadThreatDetails(threatId)
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    private fun loadThreatDetails(threatId: String?) {
        activityScope.launch {
            val record = if (!threatId.isNullOrBlank()) {
                repository.getThreatById(threatId)
            } else {
                repository.getAllThreats().firstOrNull()
            }

            if (record != null) {
                bindRecord(record)
            } else {
                findViewById<TextView>(R.id.tvDetailAppName).text = "Threat Record Not Found"
                findViewById<TextView>(R.id.tvDetailReasons).text = "The requested threat record could not be located."
            }
        }
    }

    private fun bindRecord(record: NotificationThreatRecord) {
        val appName = NotificationAppUtils.getAppLabel(this, record.packageName)
        val appIcon = NotificationAppUtils.getAppIcon(this, record.packageName)

        findViewById<TextView>(R.id.tvDetailAppName).text = appName
        appIcon?.let {
            findViewById<ImageView>(R.id.ivDetailAppIcon).setImageDrawable(it)
        }

        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        findViewById<TextView>(R.id.tvDetailTimestamp).text = dateFormat.format(Date(record.timestampMillis))

        val severityBadge = findViewById<TextView>(R.id.tvDetailSeverityBadge)
        val isMalicious = record.threatResult.threatLevel == ThreatLevel.MALICIOUS
        severityBadge.text = record.threatResult.threatLevel.name
        severityBadge.setTextColor(getColor(if (isMalicious) R.color.qr_danger else R.color.accent_cyan))

        findViewById<TextView>(R.id.tvDetailReasons).text = record.threatResult.reasons.joinToString(separator = "\n") { "• ${it.trim()}" }
        findViewById<TextView>(R.id.tvDetailAction).text = record.threatResult.recommendedAction
    }
}
