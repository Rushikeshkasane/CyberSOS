package com.example.cybersos.urlscanner.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import java.util.Locale

class WebShareReceiverActivity : QrThemeActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val urlToScan = extractUrlFromIntent(intent)
        if (urlToScan.isNullOrBlank() || !isValidWebUrl(urlToScan)) {
            Toast.makeText(this, R.string.url_scan_target_missing, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val scanIntent = Intent(this, URLScanActivity::class.java).apply {
            putExtra(URLDashboardActivity.EXTRA_URL_INPUT, urlToScan)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        startActivity(scanIntent)
        finish()
    }

    companion object {
        fun extractUrlFromIntent(intent: Intent?): String? {
            if (intent == null) return null
            when (intent.action) {
                Intent.ACTION_VIEW -> {
                    intent.dataString?.let { return it }
                }
                Intent.ACTION_SEND -> {
                    if (intent.type == "text/plain") {
                        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                        return extractUrlFromSharedText(sharedText)
                    }
                }
            }
            return null
        }

        fun extractUrlFromSharedText(text: String?): String? {
            if (text.isNullOrBlank()) return null
            val trimmed = text.trim()
            if (isValidWebUrl(trimmed)) return prepUrl(trimmed)

            val urlRegex = Regex("""https?://[^\s<>"']+|www\.[^\s<>"']+|[a-zA-Z0-9][-a-zA-Z0-9@:%._+~#=]{1,256}\.[a-zA-Z0-9()]{1,6}\b([-a-zA-Z0-9()@:%_+.~#?&/=]*)""")
            val match = urlRegex.find(trimmed)
            return match?.value?.let { prepUrl(it) }
        }

        private fun prepUrl(url: String): String {
            val trimmed = url.trim()
            return if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                "https://$trimmed"
            } else {
                trimmed
            }
        }

        fun isValidWebUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.lowercase(Locale.ROOT)
            if (lower.startsWith("file://") ||
                lower.startsWith("content://") ||
                lower.startsWith("ftp://") ||
                lower.startsWith("javascript:") ||
                lower.startsWith("data:")
            ) {
                return false
            }
            return try {
                val uri = java.net.URI(url)
                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
            } catch (_: Exception) {
                false
            }
        }
    }
}
