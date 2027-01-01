package com.example.cybersos.evidencevault.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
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

class EvidenceHistoryActivity : AppCompatActivity() {

    private lateinit var adapter: CustodyTimelineAdapter
    private var filterEvidenceId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_history)
        filterEvidenceId = intent.getStringExtra(EvidenceVaultExtras.EXTRA_FILTER_EVIDENCE_ID)

        adapter = CustodyTimelineAdapter()
        findViewById<RecyclerView>(R.id.rvEvHistoryTimeline).apply {
            layoutManager = LinearLayoutManager(this@EvidenceHistoryActivity)
            adapter = this@EvidenceHistoryActivity.adapter
        }
        findViewById<ImageButton>(R.id.btnEvHistoryBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val events = withContext(Dispatchers.IO) {
                val repository = LocalEvidenceVaultRepository(this@EvidenceHistoryActivity)
                filterEvidenceId?.let(repository::getCustodyEventsForEvidence)
                    ?: repository.getAllCustodyEvents()
            }.filterNot { it.isSampleData }
            adapter.submitList(events)
            findViewById<RecyclerView>(R.id.rvEvHistoryTimeline).visibility =
                if (events.isEmpty()) View.GONE else View.VISIBLE
            findViewById<TextView>(R.id.tvEvHistoryEmpty).visibility =
                if (events.isEmpty()) View.VISIBLE else View.GONE
            findViewById<TextView>(R.id.tvEvHistoryFilter).apply {
                text = filterEvidenceId?.let { getString(R.string.ev_history_filtered, it) }.orEmpty()
                visibility = if (filterEvidenceId.isNullOrBlank()) View.GONE else View.VISIBLE
            }
        }
    }
}
