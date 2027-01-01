package com.example.cybersos.evidencevault.ui

import androidx.appcompat.app.AppCompatActivity
import android.content.Intent
import android.os.Bundle

class ChainOfCustodyActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, EvidenceHistoryActivity::class.java).apply {
            intent.getStringExtra(EvidenceVaultExtras.EXTRA_FILTER_EVIDENCE_ID)?.let {
                putExtra(EvidenceVaultExtras.EXTRA_FILTER_EVIDENCE_ID, it)
            }
        })
        finish()
    }
}
