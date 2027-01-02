package com.example.cybersos.evidencevault.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cybersos.R
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EvidenceVaultDashboardActivity : AppCompatActivity() {

    private lateinit var recentAdapter: EvidenceListAdapter
    private lateinit var recentList: RecyclerView
    private lateinit var emptyRecent: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_dashboard)

        recentList = findViewById(R.id.rvEvRecentEvidence)
        emptyRecent = findViewById(R.id.tvEvRecentEmpty)
        recentAdapter = EvidenceListAdapter(onClick = { record ->
            startActivity(Intent(this, EvidenceDetailsActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, record.evidenceId)
            })
        })
        recentList.layoutManager = LinearLayoutManager(this)
        recentList.adapter = recentAdapter

        findViewById<View>(R.id.btnEvAddEvidence).setOnClickListener {
            startActivity(Intent(this, AddEvidenceActivity::class.java))
        }
        findViewById<View>(R.id.btnEvViewLibrary).setOnClickListener {
            startActivity(Intent(this, EvidenceLibraryActivity::class.java))
        }
        findViewById<View>(R.id.btnEvDashboardVerify).setOnClickListener {
            startActivity(Intent(this, EvidenceVerificationActivity::class.java))
        }
        findViewById<View>(R.id.btnEvDashboardHistory).setOnClickListener {
            startActivity(Intent(this, EvidenceHistoryActivity::class.java))
        }
        findViewById<View>(R.id.btnEvDashboardIncidents).setOnClickListener {
            startActivity(Intent(this, IncidentManagementActivity::class.java))
        }
        findViewById<View>(R.id.btnEvDashboardExport).setOnClickListener {
            startActivity(Intent(this, EvidenceExportActivity::class.java))
        }
        findViewById<View>(R.id.btnEvDashboardBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val recent = withContext(Dispatchers.IO) {
                LocalEvidenceVaultRepository(this@EvidenceVaultDashboardActivity)
                    .getAllEvidence().take(3)
            }
            recentAdapter.submitList(recent)
            recentList.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
            emptyRecent.visibility = if (recent.isEmpty()) View.VISIBLE else View.GONE
        }
    }
}
