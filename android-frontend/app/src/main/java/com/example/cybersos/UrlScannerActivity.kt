package com.example.cybersos

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.cybersos.urlscanner.ui.URLDashboardActivity

class UrlScannerActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, URLDashboardActivity::class.java))
        finish()
    }
}
