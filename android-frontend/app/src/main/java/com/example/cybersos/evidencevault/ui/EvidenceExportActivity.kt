package com.example.cybersos.evidencevault.ui

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.CustodyEvent
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.ExportFormat
import com.example.cybersos.evidencevault.model.ExportPackageItem
import com.example.cybersos.evidencevault.model.IncidentRecord
import com.example.cybersos.evidencevault.repository.EvidenceVaultRepository
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import com.example.cybersos.evidencevault.utils.EvidenceExportUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class EvidenceExportActivity : AppCompatActivity() {

    private val repository: EvidenceVaultRepository by lazy(LazyThreadSafetyMode.NONE) {
        LocalEvidenceVaultRepository(this)
    }
    private lateinit var adapter: ExportContentAdapter

    private var preselectedEvidenceId: String? = null
    private var allEvidence: List<EvidenceRecord> = emptyList()
    private var allIncidents: List<IncidentRecord> = emptyList()
    private var allEvents: List<CustodyEvent> = emptyList()

    private var selectedEvidenceId: String? = null
    private var selectedIncidentId: String? = null
    private var selectedFormat: ExportFormat = ExportFormat.PDF
    private var isExporting = false

    private lateinit var spinnerEvidence: Spinner
    private lateinit var spinnerIncident: Spinner
    private lateinit var tvScope: TextView
    private lateinit var cardFormatPdf: View
    private lateinit var cardFormatJson: View
    private lateinit var cardFormatZip: View
    private lateinit var layoutProgress: View
    private lateinit var tvProgressText: TextView
    private lateinit var cardStatus: View
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusMsg: TextView
    private lateinit var btnExport: AppCompatButton

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        if (uri != null) {
            performExport(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_export)

        preselectedEvidenceId = intent.getStringExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID)
        selectedEvidenceId = preselectedEvidenceId
        if (!preselectedEvidenceId.isNullOrBlank()) {
            selectedFormat = ExportFormat.ZIP
        }

        bindViews()
        setupListeners()
        updateFormatSelectionUi()
    }

    override fun onResume() {
        super.onResume()
        loadVaultData()
    }

    private fun bindViews() {
        spinnerEvidence = findViewById(R.id.spinnerEvExportEvidence)
        spinnerIncident = findViewById(R.id.spinnerEvExportIncident)
        tvScope = findViewById(R.id.tvEvExportScope)
        cardFormatPdf = findViewById(R.id.cardEvFormatPdf)
        cardFormatJson = findViewById(R.id.cardEvFormatJson)
        cardFormatZip = findViewById(R.id.cardEvFormatZip)
        layoutProgress = findViewById(R.id.layoutEvExportProgress)
        tvProgressText = findViewById(R.id.tvEvExportProgressText)
        cardStatus = findViewById(R.id.cardEvExportStatus)
        tvStatusTitle = findViewById(R.id.tvEvExportStatusTitle)
        tvStatusMsg = findViewById(R.id.tvEvExportStatusMsg)
        btnExport = findViewById(R.id.btnEvExportPackage)

        val rvContents = findViewById<RecyclerView>(R.id.rvEvExportContents)
        adapter = ExportContentAdapter()
        rvContents.layoutManager = LinearLayoutManager(this)
        rvContents.adapter = adapter
    }

    private fun setupListeners() {
        findViewById<ImageButton>(R.id.btnEvExportBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        cardFormatPdf.setOnClickListener {
            selectedFormat = ExportFormat.PDF
            updateFormatSelectionUi()
            refreshScopePreview()
        }
        cardFormatJson.setOnClickListener {
            selectedFormat = ExportFormat.JSON
            updateFormatSelectionUi()
            refreshScopePreview()
        }
        cardFormatZip.setOnClickListener {
            selectedFormat = ExportFormat.ZIP
            updateFormatSelectionUi()
            refreshScopePreview()
        }
        btnExport.setOnClickListener {
            startExportPicker()
        }
    }

    private fun loadVaultData() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                Triple(
                    repository.getAllEvidence(),
                    repository.getAllIncidents(),
                    repository.getAllCustodyEvents()
                )
            }
            allEvidence = loaded.first
            allIncidents = loaded.second
            allEvents = loaded.third
            bindSpinners()
            refreshScopePreview()
        }
    }

    private fun bindSpinners() {
        val evidenceLabels = mutableListOf(getString(R.string.ev_export_all_evidence))
        allEvidence.forEach { evidenceLabels.add("${it.displayTitle} (${it.evidenceId})") }
        spinnerEvidence.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            evidenceLabels
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        val initialEvIdx = preselectedEvidenceId?.let { id ->
            allEvidence.indexOfFirst { it.evidenceId == id }.takeIf { it >= 0 }?.plus(1)
        } ?: 0
        spinnerEvidence.setSelection(initialEvIdx)

        spinnerEvidence.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedEvidenceId = if (position > 0) allEvidence.getOrNull(position - 1)?.evidenceId else null
                refreshScopePreview()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        val incidentLabels = mutableListOf(getString(R.string.ev_export_all_incidents))
        allIncidents.forEach { incidentLabels.add("${it.incidentId} — ${it.title}") }
        spinnerIncident.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            incidentLabels
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        spinnerIncident.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedIncidentId = if (position > 0) allIncidents.getOrNull(position - 1)?.incidentId else null
                refreshScopePreview()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun filteredScope(): Triple<List<EvidenceRecord>, List<IncidentRecord>, List<CustodyEvent>> {
        val evidence = allEvidence.filter { record ->
            val matchesEvidence = selectedEvidenceId == null || record.evidenceId == selectedEvidenceId
            val matchesIncident = selectedIncidentId == null || record.incidentId == selectedIncidentId
            matchesEvidence && matchesIncident
        }
        val evidenceIds = evidence.map { it.evidenceId }.toSet()
        val linkedIncidentIds = evidence.mapNotNull { it.incidentId }.toSet()
        val incidents = allIncidents.filter { incident ->
            when {
                selectedIncidentId != null -> incident.incidentId == selectedIncidentId
                selectedEvidenceId != null -> incident.incidentId in linkedIncidentIds
                else -> true
            }
        }
        val events = allEvents.filter { it.evidenceId in evidenceIds }
        return Triple(evidence, incidents, events)
    }

    private fun updateFormatSelectionUi() {
        cardFormatPdf.setBackgroundResource(
            if (selectedFormat == ExportFormat.PDF) R.drawable.ev_format_selected_bg else R.drawable.ev_card_ripple_bg
        )
        cardFormatJson.setBackgroundResource(
            if (selectedFormat == ExportFormat.JSON) R.drawable.ev_format_selected_bg else R.drawable.ev_card_ripple_bg
        )
        cardFormatZip.setBackgroundResource(
            if (selectedFormat == ExportFormat.ZIP) R.drawable.ev_format_selected_bg else R.drawable.ev_card_ripple_bg
        )
        btnExport.text = getString(R.string.ev_export_btn, selectedFormat.name)
    }

    private fun refreshScopePreview() {
        val (evidence, incidents, events) = filteredScope()
        tvScope.text = getString(
            R.string.ev_export_scope_summary,
            evidence.size,
            incidents.size,
            events.size
        )

        val included = getString(R.string.ev_export_badge_included)
        val zipOnly = getString(R.string.ev_export_badge_zip_only)
        val noData = getString(R.string.ev_export_badge_empty)

        val hasEvidence = evidence.isNotEmpty()
        val hasIncidents = incidents.isNotEmpty()
        val hasEvents = events.isNotEmpty()
        val isZip = selectedFormat == ExportFormat.ZIP

        adapter.submitList(
            listOf(
                ExportPackageItem(
                    id = "originals",
                    title = getString(R.string.ev_export_item_originals_title),
                    subtitle = getString(R.string.ev_export_item_originals_desc),
                    availableLocally = isZip && hasEvidence,
                    statusText = when {
                        !hasEvidence -> noData
                        isZip -> included
                        else -> zipOnly
                    }
                ),
                ExportPackageItem(
                    id = "manifest",
                    title = getString(R.string.ev_export_item_manifest_title),
                    subtitle = getString(R.string.ev_export_item_manifest_desc),
                    availableLocally = hasEvidence,
                    statusText = if (hasEvidence) included else noData
                ),
                ExportPackageItem(
                    id = "hashes",
                    title = getString(R.string.ev_export_item_hashes_title),
                    subtitle = getString(R.string.ev_export_item_hashes_desc),
                    availableLocally = hasEvidence,
                    statusText = if (hasEvidence) included else noData
                ),
                ExportPackageItem(
                    id = "metadata",
                    title = getString(R.string.ev_export_item_metadata_title),
                    subtitle = getString(R.string.ev_export_item_metadata_desc),
                    availableLocally = hasEvidence,
                    statusText = if (hasEvidence) included else noData
                ),
                ExportPackageItem(
                    id = "custody",
                    title = getString(R.string.ev_export_item_custody_title),
                    subtitle = getString(R.string.ev_export_item_custody_desc),
                    availableLocally = hasEvents,
                    statusText = if (hasEvents) included else noData
                ),
                ExportPackageItem(
                    id = "verification",
                    title = getString(R.string.ev_export_item_verification_title),
                    subtitle = getString(R.string.ev_export_item_verification_desc),
                    availableLocally = hasEvidence,
                    statusText = if (hasEvidence) included else noData
                ),
                ExportPackageItem(
                    id = "incident",
                    title = getString(R.string.ev_export_item_incident_title),
                    subtitle = getString(R.string.ev_export_item_incident_desc),
                    availableLocally = hasIncidents,
                    statusText = if (hasIncidents) included else noData
                )
            )
        )
    }

    private fun startExportPicker() {
        if (isExporting) return
        val (evidence, _, _) = filteredScope()
        if (evidence.isEmpty()) {
            showStatus(
                success = false,
                title = getString(R.string.ev_export_failure_title),
                message = getString(R.string.ev_export_empty_error)
            )
            return
        }

        cardStatus.visibility = View.GONE
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val suggestedName = "cybersos_evidence_$stamp.${selectedFormat.extension}"
        createDocumentLauncher.launch(suggestedName)
    }

    private fun performExport(destinationUri: Uri) {
        val (evidence, incidents, events) = filteredScope()
        val format = selectedFormat
        setBusy(true, format)

        lifecycleScope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    val result = EvidenceExportUtils.exportToUri(
                        context = this@EvidenceExportActivity,
                        destinationUri = destinationUri,
                        format = format,
                        evidenceItems = evidence,
                        incidents = incidents,
                        custodyEvents = events
                    )
                    var completed = if (result.success) {
                        result.copy(
                            message = "${result.message}\n${
                                getString(
                                    R.string.ev_export_saved_location,
                                    savedLocation(destinationUri)
                                )
                            }"
                        )
                    } else {
                        result
                    }
                    if (completed.success) {
                        try {
                            repository.recordEvidenceExported(
                                evidenceIds = evidence.map { it.evidenceId },
                                formatLabel = format.name,
                                detail = completed.message
                            )
                        } catch (error: Exception) {
                            Log.e(TAG, "Export was saved but activity could not be recorded", error)
                            completed = completed.copy(
                                message = "${completed.message}\n${getString(R.string.ev_export_activity_record_failed)}"
                            )
                        }
                    }
                    completed
                }
                setBusy(false, format)
                if (outcome.success) {
                    showStatus(
                        success = true,
                        title = getString(R.string.ev_export_success_title),
                        message = outcome.message
                    )
                    loadVaultData()
                } else {
                    showStatus(
                        success = false,
                        title = getString(R.string.ev_export_failure_title),
                        message = outcome.message
                    )
                }
            } catch (error: Exception) {
                Log.e(TAG, "Unable to complete evidence export", error)
                setBusy(false, format)
                showStatus(
                    success = false,
                    title = getString(R.string.ev_export_failure_title),
                    message = error.localizedMessage
                        ?: getString(R.string.ev_export_unexpected_failure)
                )
            }
        }
    }

    private fun setBusy(busy: Boolean, format: ExportFormat) {
        isExporting = busy
        layoutProgress.visibility = if (busy) View.VISIBLE else View.GONE
        tvProgressText.text = getString(R.string.ev_export_in_progress, format.name)
        btnExport.isEnabled = !busy
        cardFormatPdf.isEnabled = !busy
        cardFormatJson.isEnabled = !busy
        cardFormatZip.isEnabled = !busy
        spinnerEvidence.isEnabled = !busy
        spinnerIncident.isEnabled = !busy
    }

    private fun showStatus(success: Boolean, title: String, message: String) {
        cardStatus.visibility = View.VISIBLE
        if (success) {
            cardStatus.backgroundTintList = ColorStateList.valueOf(getColor(R.color.ev_success_soft))
            tvStatusTitle.setTextColor(getColor(R.color.ev_success_green))
        } else {
            cardStatus.backgroundTintList = ColorStateList.valueOf(getColor(R.color.ev_danger_soft))
            tvStatusTitle.setTextColor(getColor(R.color.ev_danger_red))
        }
        tvStatusTitle.text = title
        tvStatusMsg.text = message
    }

    private fun savedLocation(uri: Uri): String {
        val displayName = try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0 && !cursor.isNull(index)) cursor.getString(index) else null
                } else {
                    null
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Saved export name unavailable; reporting document URI", error)
            null
        }
        return listOfNotNull(displayName, uri.toString()).joinToString("\n")
    }

    companion object {
        private const val TAG = "EvidenceExportActivity"
    }
}
