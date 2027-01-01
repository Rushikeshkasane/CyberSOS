package com.example.cybersos.evidencevault.ui

import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cybersos.R
import com.example.cybersos.evidencevault.repository.EvidenceVaultRepository
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChainOfCustodyActivity : AppCompatActivity() {

    private val navigationGuard = VaultNavigationGuard()
    private lateinit var repository: EvidenceVaultRepository
    private lateinit var adapter: CustodyTimelineAdapter

    private var filterEvidenceId: String? = null

    private lateinit var layoutFilter: View
    private lateinit var tvFilterLabel: TextView
    private lateinit var rvCustody: RecyclerView
    private lateinit var layoutEmpty: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_custody)

        repository = LocalEvidenceVaultRepository(this)
        EvidenceVaultBottomNavigation.bind(this, VaultBottomTab.CUSTODY, navigationGuard)

        filterEvidenceId = intent.getStringExtra(EvidenceVaultExtras.EXTRA_FILTER_EVIDENCE_ID)

        layoutFilter = findViewById(R.id.layoutEvCustodyFilter)
        tvFilterLabel = findViewById(R.id.tvEvCustodyFilterLabel)
        rvCustody = findViewById(R.id.rvEvCustody)
        layoutEmpty = findViewById(R.id.layoutEvCustodyEmpty)

        adapter = CustodyTimelineAdapter()
        rvCustody.layoutManager = LinearLayoutManager(this)
        rvCustody.adapter = adapter

        findViewById<ImageButton>(R.id.btnEvCustodyBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        findViewById<TextView>(R.id.btnEvCustodyShowAll).setOnClickListener {
            filterEvidenceId = null
            loadEvents()
        }
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
        loadEvents()
    }

    private fun loadEvents() {
        val currentFilter = filterEvidenceId
        if (currentFilter.isNullOrBlank()) {
            layoutFilter.visibility = View.GONE
        } else {
            layoutFilter.visibility = View.VISIBLE
            tvFilterLabel.text = getString(R.string.ev_custody_filter_label, currentFilter)
        }

        lifecycleScope.launch {
            val events = withContext(Dispatchers.IO) {
                if (currentFilter.isNullOrBlank()) {
                    repository.getAllCustodyEvents()
                } else {
                    repository.getCustodyEventsForEvidence(currentFilter)
                }
            }
            adapter.submitList(events)
            if (events.isEmpty()) {
                rvCustody.visibility = View.GONE
                layoutEmpty.visibility = View.VISIBLE
            } else {
                rvCustody.visibility = View.VISIBLE
                layoutEmpty.visibility = View.GONE
            }
        }
    }
}
