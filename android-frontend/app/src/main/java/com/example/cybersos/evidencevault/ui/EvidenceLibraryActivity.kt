package com.example.cybersos.evidencevault.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.EvidenceFileType
import com.example.cybersos.evidencevault.model.VerificationStatus
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class EvidenceLibraryActivity : AppCompatActivity() {

    private lateinit var adapter: EvidenceListAdapter
    private lateinit var search: EditText
    private lateinit var recycler: RecyclerView
    private lateinit var emptyState: View
    private lateinit var typeFilter: Spinner
    private lateinit var statusFilter: Spinner
    private var allEvidence: List<EvidenceRecord> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_library)
        search = findViewById(R.id.etEvLibrarySearch)
        recycler = findViewById(R.id.rvEvLibrary)
        emptyState = findViewById(R.id.layoutEvLibraryEmpty)
        typeFilter = findViewById(R.id.spinnerEvLibraryType)
        statusFilter = findViewById(R.id.spinnerEvLibraryStatus)
        typeFilter.adapter = ArrayAdapter.createFromResource(
            this,
            R.array.ev_library_type_filter_labels,
            android.R.layout.simple_spinner_item
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        statusFilter.adapter = ArrayAdapter.createFromResource(
            this,
            R.array.ev_library_status_filter_labels,
            android.R.layout.simple_spinner_item
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        adapter = EvidenceListAdapter(
            onClick = { record ->
                startActivity(Intent(this, EvidenceDetailsActivity::class.java).apply {
                    putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, record.evidenceId)
                })
            },
            onExport = { record ->
                startActivity(Intent(this, EvidenceExportActivity::class.java).apply {
                    putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, record.evidenceId)
                })
            }
        )
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        findViewById<ImageButton>(R.id.btnEvLibraryBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        findViewById<View>(R.id.btnEvLibraryAdd).setOnClickListener {
            startActivity(Intent(this, AddEvidenceActivity::class.java))
        }
        findViewById<ImageButton>(R.id.btnEvLibraryClearSearch).setOnClickListener {
            search.text.clear()
            typeFilter.setSelection(0)
            statusFilter.setSelection(0)
        }
        findViewById<TextView>(R.id.btnEvLibraryEmptyAction).setOnClickListener {
            startActivity(Intent(this, AddEvidenceActivity::class.java))
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                findViewById<View>(R.id.btnEvLibraryClearSearch).visibility =
                    if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                filterEvidence()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        val filterListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                filterEvidence()
            }
        }
        typeFilter.onItemSelectedListener = filterListener
        statusFilter.onItemSelectedListener = filterListener
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            allEvidence = withContext(Dispatchers.IO) {
                LocalEvidenceVaultRepository(this@EvidenceLibraryActivity).getAllEvidence()
            }
            filterEvidence()
        }
    }

    private fun filterEvidence() {
        val query = search.text.toString().trim().lowercase(Locale.ROOT)
        val selectedType = listOf(
            null,
            EvidenceFileType.IMAGE,
            EvidenceFileType.PDF,
            EvidenceFileType.DOC,
            EvidenceFileType.TEXT,
            EvidenceFileType.OTHER
        ).getOrNull(typeFilter.selectedItemPosition)
        val selectedStatus = listOf(
            null,
            VerificationStatus.NOT_VERIFIED,
            VerificationStatus.MATCH,
            VerificationStatus.MISMATCH,
            VerificationStatus.UNAVAILABLE
        ).getOrNull(statusFilter.selectedItemPosition)
        val results = allEvidence.filter { record ->
            (query.isBlank() ||
                record.displayTitle.lowercase(Locale.ROOT).contains(query) ||
                record.evidenceId.lowercase(Locale.ROOT).contains(query) ||
                record.originalFileName.lowercase(Locale.ROOT).contains(query)) &&
                (selectedType == null || record.fileType == selectedType) &&
                (selectedStatus == null || record.verificationStatus == selectedStatus)
        }
        adapter.submitList(results)
        recycler.visibility = if (results.isEmpty()) View.GONE else View.VISIBLE
        emptyState.visibility = if (results.isEmpty()) View.VISIBLE else View.GONE

        val title = findViewById<TextView>(R.id.tvEvLibraryEmptyTitle)
        val description = findViewById<TextView>(R.id.tvEvLibraryEmptyDesc)
        val action = findViewById<TextView>(R.id.btnEvLibraryEmptyAction)
        if (allEvidence.isEmpty()) {
            title.setText(R.string.ev_library_empty_title)
            description.setText(R.string.ev_library_empty_desc)
            action.visibility = View.VISIBLE
        } else {
            title.setText(R.string.ev_library_no_match_title)
            description.setText(R.string.ev_library_no_match_desc)
            action.visibility = View.GONE
        }
    }
}
