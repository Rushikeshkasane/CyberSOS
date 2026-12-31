package com.example.cybersos.evidencevault.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.VaultSummary
import com.example.cybersos.evidencevault.repository.EvidenceVaultRepository
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EvidenceVaultDashboardActivity : AppCompatActivity() {

    private val navigationGuard = VaultNavigationGuard()
    private lateinit var repository: EvidenceVaultRepository
    private lateinit var recentAdapter: EvidenceListAdapter

    private lateinit var tvTotalEvidence: TextView
    private lateinit var tvTotalIncidents: TextView
    private lateinit var tvTotalVerified: TextView
    private lateinit var cardVerificationSummary: View
    private lateinit var tvSummaryMatch: TextView
    private lateinit var tvSummaryMismatch: TextView
    private lateinit var tvSummaryUnverified: TextView
    private lateinit var layoutRecentHeader: View
    private lateinit var rvRecentEvidence: RecyclerView
    private lateinit var cardEmptyDashboard: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_dashboard)

        repository = LocalEvidenceVaultRepository(this)
        EvidenceVaultBottomNavigation.bind(this, VaultBottomTab.VAULT, navigationGuard)

        bindViews()
        setupListeners()
        setupRecentList()
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
        loadVaultSummary()
    }

    private fun bindViews() {
        tvTotalEvidence = findViewById(R.id.tvEvTotalEvidence)
        tvTotalIncidents = findViewById(R.id.tvEvTotalIncidents)
        tvTotalVerified = findViewById(R.id.tvEvTotalVerified)
        cardVerificationSummary = findViewById(R.id.cardEvVerificationSummary)
        tvSummaryMatch = findViewById(R.id.tvEvSummaryMatch)
        tvSummaryMismatch = findViewById(R.id.tvEvSummaryMismatch)
        tvSummaryUnverified = findViewById(R.id.tvEvSummaryUnverified)
        layoutRecentHeader = findViewById(R.id.layoutEvRecentHeader)
        rvRecentEvidence = findViewById(R.id.rvEvRecentEvidence)
        cardEmptyDashboard = findViewById(R.id.cardEvEmptyDashboard)
    }

    private fun setupListeners() {
        findViewById<ImageButton>(R.id.btnEvDashboardBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        findViewById<AppCompatButton>(R.id.btnEvAddEvidence).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, AddEvidenceActivity::class.java))
        }
        findViewById<View>(R.id.btnEvViewLibrary).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, EvidenceLibraryActivity::class.java))
        }
        findViewById<View>(R.id.cardEvStatEvidence).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, EvidenceLibraryActivity::class.java))
        }
        findViewById<View>(R.id.cardEvStatIncidents).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, IncidentManagementActivity::class.java))
        }
        findViewById<View>(R.id.cardEvStatVerified).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, EvidenceVerificationActivity::class.java))
        }
        findViewById<View>(R.id.cardEvNavIntegrity).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, EvidenceVerificationActivity::class.java))
        }
        findViewById<View>(R.id.cardEvNavIncidents).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, IncidentManagementActivity::class.java))
        }
        findViewById<View>(R.id.cardEvNavCustody).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, ChainOfCustodyActivity::class.java))
        }
        findViewById<View>(R.id.cardEvNavExport).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, EvidenceExportActivity::class.java))
        }
        findViewById<TextView>(R.id.btnEvRecentSeeAll).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, EvidenceLibraryActivity::class.java))
        }
    }

    private fun setupRecentList() {
        recentAdapter = EvidenceListAdapter { record ->
            val intent = Intent(this, EvidenceDetailsActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, record.evidenceId)
            }
            navigationGuard.navigate(this, intent)
        }
        rvRecentEvidence.layoutManager = LinearLayoutManager(this)
        rvRecentEvidence.adapter = recentAdapter
    }

    private fun loadVaultSummary() {
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) { repository.getVaultSummary() }
            renderSummary(summary)
        }
    }

    private fun renderSummary(summary: VaultSummary) {
        tvTotalEvidence.text = summary.totalEvidence.toString()
        tvTotalIncidents.text = summary.totalIncidents.toString()
        tvTotalVerified.text = summary.matchCount.toString()

        if (summary.totalEvidence > 0) {
            cardVerificationSummary.visibility = View.VISIBLE
            tvSummaryMatch.text = summary.matchCount.toString()
            tvSummaryMismatch.text = summary.mismatchCount.toString()
            tvSummaryUnverified.text = (summary.notVerifiedCount + summary.unavailableCount).toString()

            layoutRecentHeader.visibility = View.VISIBLE
            rvRecentEvidence.visibility = View.VISIBLE
            cardEmptyDashboard.visibility = View.GONE
            recentAdapter.submitList(summary.recentEvidence)
        } else {
            cardVerificationSummary.visibility = View.GONE
            layoutRecentHeader.visibility = View.GONE
            rvRecentEvidence.visibility = View.GONE
            cardEmptyDashboard.visibility = View.VISIBLE
        }
    }
}
