package com.example.cybersos.evidencevault.ui

import android.app.DatePickerDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.DateFilterOption
import com.example.cybersos.evidencevault.model.EvidenceFileType
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.IncidentRecord
import com.example.cybersos.evidencevault.model.VerificationStatus
import com.example.cybersos.evidencevault.repository.EvidenceVaultRepository
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

class EvidenceLibraryActivity : AppCompatActivity() {

    private val navigationGuard = VaultNavigationGuard()
    private lateinit var repository: EvidenceVaultRepository
    private lateinit var adapter: EvidenceListAdapter

    private var allEvidence: List<EvidenceRecord> = emptyList()
    private var allIncidents: List<IncidentRecord> = emptyList()
    private var selectedFileType: EvidenceFileType? = null
    private var selectedStatus: VerificationStatus? = null
    private var selectedIncidentFilter: String? = null
    private var dateFilterOption: DateFilterOption = DateFilterOption.ALL_DATES
    private var pickedDateMillis: Long? = null

    private lateinit var tvCount: TextView
    private lateinit var etSearch: EditText
    private lateinit var btnClearSearch: ImageButton
    private lateinit var chipGroupType: ChipGroup
    private lateinit var tvStatusFilterLabel: TextView
    private lateinit var tvIncidentFilterLabel: TextView
    private lateinit var tvDateFilterLabel: TextView
    private lateinit var btnClearAllFilters: TextView
    private lateinit var rvLibrary: RecyclerView
    private lateinit var layoutEmpty: View
    private lateinit var tvEmptyTitle: TextView
    private lateinit var tvEmptyDesc: TextView
    private lateinit var btnEmptyAction: AppCompatButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_library)

        repository = LocalEvidenceVaultRepository(this)
        EvidenceVaultBottomNavigation.bind(this, VaultBottomTab.LIBRARY, navigationGuard)

        bindViews()
        setupListeners()
        setupRecyclerView()
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
        loadEvidence()
    }

    private fun bindViews() {
        tvCount = findViewById(R.id.tvEvLibraryCount)
        etSearch = findViewById(R.id.etEvLibrarySearch)
        btnClearSearch = findViewById(R.id.btnEvLibraryClearSearch)
        chipGroupType = findViewById(R.id.chipGroupEvFileType)
        tvStatusFilterLabel = findViewById(R.id.tvEvStatusFilterLabel)
        tvIncidentFilterLabel = findViewById(R.id.tvEvIncidentFilterLabel)
        tvDateFilterLabel = findViewById(R.id.tvEvDateFilterLabel)
        btnClearAllFilters = findViewById(R.id.btnEvClearAllFilters)
        rvLibrary = findViewById(R.id.rvEvLibrary)
        layoutEmpty = findViewById(R.id.layoutEvLibraryEmpty)
        tvEmptyTitle = findViewById(R.id.tvEvLibraryEmptyTitle)
        tvEmptyDesc = findViewById(R.id.tvEvLibraryEmptyDesc)
        btnEmptyAction = findViewById(R.id.btnEvLibraryEmptyAction)
    }

    private fun setupListeners() {
        findViewById<ImageButton>(R.id.btnEvLibraryBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        findViewById<ImageButton>(R.id.btnEvLibraryAdd).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, AddEvidenceActivity::class.java))
        }
        btnEmptyAction.setOnClickListener {
            if (allEvidence.isEmpty()) {
                navigationGuard.navigate(this, Intent(this, AddEvidenceActivity::class.java))
            } else {
                resetFilters()
            }
        }
        btnClearSearch.setOnClickListener {
            etSearch.text.clear()
        }
        btnClearAllFilters.setOnClickListener {
            resetFilters()
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                btnClearSearch.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                applyFilters()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        chipGroupType.setOnCheckedStateChangeListener { _, checkedIds ->
            selectedFileType = when (checkedIds.firstOrNull()) {
                R.id.chipEvTypeImage -> EvidenceFileType.IMAGE
                R.id.chipEvTypePdf -> EvidenceFileType.PDF
                R.id.chipEvTypeDoc -> EvidenceFileType.DOC
                R.id.chipEvTypeText -> EvidenceFileType.TEXT
                R.id.chipEvTypeOther -> EvidenceFileType.OTHER
                else -> null
            }
            applyFilters()
        }

        findViewById<View>(R.id.btnEvStatusFilter).setOnClickListener { anchor ->
            showStatusFilterMenu(anchor)
        }
        findViewById<View>(R.id.btnEvIncidentFilter).setOnClickListener { anchor ->
            showIncidentFilterMenu(anchor)
        }
        findViewById<View>(R.id.btnEvDateFilter).setOnClickListener { anchor ->
            showDateFilterMenu(anchor)
        }
    }

    private fun setupRecyclerView() {
        adapter = EvidenceListAdapter { record ->
            val intent = Intent(this, EvidenceDetailsActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, record.evidenceId)
            }
            navigationGuard.navigate(this, intent)
        }
        rvLibrary.layoutManager = LinearLayoutManager(this)
        rvLibrary.adapter = adapter
    }

    private fun loadEvidence() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                Pair(repository.getAllEvidence(), repository.getAllIncidents())
            }
            allEvidence = loaded.first
            allIncidents = loaded.second
            applyFilters()
        }
    }

    private fun showStatusFilterMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 0, 0, getString(R.string.ev_status_all))
        menu.menu.add(0, 1, 1, getString(R.string.ev_status_match))
        menu.menu.add(0, 2, 2, getString(R.string.ev_status_mismatch))
        menu.menu.add(0, 3, 3, getString(R.string.ev_status_not_verified))
        menu.menu.add(0, 4, 4, getString(R.string.ev_status_unavailable))
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> {
                    selectedStatus = null
                    tvStatusFilterLabel.setText(R.string.ev_status_all)
                }
                1 -> {
                    selectedStatus = VerificationStatus.MATCH
                    tvStatusFilterLabel.text = getString(R.string.ev_library_filter_status, getString(R.string.ev_status_match))
                }
                2 -> {
                    selectedStatus = VerificationStatus.MISMATCH
                    tvStatusFilterLabel.text = getString(R.string.ev_library_filter_status, getString(R.string.ev_status_mismatch))
                }
                3 -> {
                    selectedStatus = VerificationStatus.NOT_VERIFIED
                    tvStatusFilterLabel.text = getString(R.string.ev_library_filter_status, getString(R.string.ev_status_not_verified))
                }
                4 -> {
                    selectedStatus = VerificationStatus.UNAVAILABLE
                    tvStatusFilterLabel.text = getString(R.string.ev_library_filter_status, getString(R.string.ev_status_unavailable))
                }
            }
            applyFilters()
            true
        }
        menu.show()
    }

    private fun showIncidentFilterMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 0, 0, getString(R.string.ev_library_filter_incident_all))
        menu.menu.add(0, 1, 1, getString(R.string.ev_unassigned))
        allIncidents.forEachIndexed { index, incident ->
            menu.menu.add(0, index + 2, index + 2, "${incident.incidentId} — ${incident.title}")
        }
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> {
                    selectedIncidentFilter = null
                    tvIncidentFilterLabel.setText(R.string.ev_library_filter_incident_all)
                }
                1 -> {
                    selectedIncidentFilter = UNASSIGNED_FILTER
                    tvIncidentFilterLabel.setText(R.string.ev_unassigned)
                }
                else -> {
                    val chosen = allIncidents.getOrNull(item.itemId - 2)
                    if (chosen != null) {
                        selectedIncidentFilter = chosen.incidentId
                        tvIncidentFilterLabel.text = getString(R.string.ev_library_filter_incident, chosen.incidentId)
                    }
                }
            }
            applyFilters()
            true
        }
        menu.show()
    }

    private fun showDateFilterMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 0, 0, getString(R.string.ev_library_date_all))
        menu.menu.add(0, 1, 1, getString(R.string.ev_library_date_today))
        menu.menu.add(0, 2, 2, getString(R.string.ev_library_date_7d))
        menu.menu.add(0, 3, 3, getString(R.string.ev_library_date_30d))
        menu.menu.add(0, 4, 4, getString(R.string.ev_library_date_pick))
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> {
                    dateFilterOption = DateFilterOption.ALL_DATES
                    pickedDateMillis = null
                    tvDateFilterLabel.setText(R.string.ev_library_date_all)
                    applyFilters()
                }
                1 -> {
                    dateFilterOption = DateFilterOption.TODAY
                    pickedDateMillis = null
                    tvDateFilterLabel.setText(R.string.ev_library_date_today)
                    applyFilters()
                }
                2 -> {
                    dateFilterOption = DateFilterOption.LAST_7_DAYS
                    pickedDateMillis = null
                    tvDateFilterLabel.setText(R.string.ev_library_date_7d)
                    applyFilters()
                }
                3 -> {
                    dateFilterOption = DateFilterOption.LAST_30_DAYS
                    pickedDateMillis = null
                    tvDateFilterLabel.setText(R.string.ev_library_date_30d)
                    applyFilters()
                }
                4 -> openDatePicker()
            }
            true
        }
        menu.show()
    }

    private fun openDatePicker() {
        val cal = Calendar.getInstance()
        DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                val selected = Calendar.getInstance().apply {
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, dayOfMonth)
                }.timeInMillis
                dateFilterOption = DateFilterOption.SPECIFIC_DATE
                pickedDateMillis = selected
                tvDateFilterLabel.text = EvidenceHashUtils.formatDateOnly(selected)
                applyFilters()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun resetFilters() {
        etSearch.text.clear()
        chipGroupType.check(R.id.chipEvTypeAll)
        selectedFileType = null
        selectedStatus = null
        selectedIncidentFilter = null
        dateFilterOption = DateFilterOption.ALL_DATES
        pickedDateMillis = null
        tvStatusFilterLabel.setText(R.string.ev_status_all)
        tvIncidentFilterLabel.setText(R.string.ev_library_filter_incident_all)
        tvDateFilterLabel.setText(R.string.ev_library_date_all)
        applyFilters()
    }

    private fun applyFilters() {
        val query = etSearch.text.toString().trim().lowercase(Locale.US)
        val hasFilters = query.isNotEmpty() ||
            selectedFileType != null ||
            selectedStatus != null ||
            selectedIncidentFilter != null ||
            dateFilterOption != DateFilterOption.ALL_DATES
        btnClearAllFilters.visibility = if (hasFilters) View.VISIBLE else View.GONE

        val now = System.currentTimeMillis()
        val todayStart = EvidenceHashUtils.startOfDayMillis(now)
        val sevenDaysAgo = todayStart - (6L * 24L * 60L * 60L * 1000L)
        val thirtyDaysAgo = todayStart - (29L * 24L * 60L * 60L * 1000L)

        val filtered = allEvidence.filter { item ->
            val matchesQuery = query.isEmpty() ||
                item.displayTitle.lowercase(Locale.US).contains(query) ||
                item.evidenceId.lowercase(Locale.US).contains(query) ||
                item.originalFileName.lowercase(Locale.US).contains(query) ||
                item.incidentId.orEmpty().lowercase(Locale.US).contains(query) ||
                item.source.lowercase(Locale.US).contains(query) ||
                item.description.lowercase(Locale.US).contains(query)

            val matchesType = selectedFileType == null || item.fileType == selectedFileType
            val matchesStatus = selectedStatus == null || item.verificationStatus == selectedStatus
            val matchesIncident = when (selectedIncidentFilter) {
                null -> true
                UNASSIGNED_FILTER -> item.incidentId.isNullOrBlank()
                else -> item.incidentId == selectedIncidentFilter
            }

            val matchesDate = when (dateFilterOption) {
                DateFilterOption.ALL_DATES -> true
                DateFilterOption.TODAY -> item.collectedAtMillis >= todayStart
                DateFilterOption.LAST_7_DAYS -> item.collectedAtMillis >= sevenDaysAgo
                DateFilterOption.LAST_30_DAYS -> item.collectedAtMillis >= thirtyDaysAgo
                DateFilterOption.SPECIFIC_DATE -> {
                    val picked = pickedDateMillis ?: return@filter true
                    item.collectedAtMillis >= EvidenceHashUtils.startOfDayMillis(picked) &&
                        item.collectedAtMillis <= EvidenceHashUtils.endOfDayMillis(picked)
                }
            }

            matchesQuery && matchesType && matchesStatus && matchesIncident && matchesDate
        }

        tvCount.text = getString(R.string.ev_library_count_format, filtered.size)
        adapter.submitList(filtered)

        if (filtered.isEmpty()) {
            rvLibrary.visibility = View.GONE
            layoutEmpty.visibility = View.VISIBLE
            if (allEvidence.isEmpty()) {
                tvEmptyTitle.setText(R.string.ev_library_empty_title)
                tvEmptyDesc.setText(R.string.ev_library_empty_desc)
                btnEmptyAction.setText(R.string.ev_btn_add_evidence)
            } else {
                tvEmptyTitle.setText(R.string.ev_library_no_match_title)
                tvEmptyDesc.setText(R.string.ev_library_no_match_desc)
                btnEmptyAction.setText(R.string.ev_library_clear_filters)
            }
        } else {
            rvLibrary.visibility = View.VISIBLE
            layoutEmpty.visibility = View.GONE
        }
    }

    companion object {
        private const val UNASSIGNED_FILTER = "__ev_unassigned__"
    }
}
