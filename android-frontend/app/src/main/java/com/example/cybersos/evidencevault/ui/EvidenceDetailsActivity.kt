package com.example.cybersos.evidencevault.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.IncidentRecord
import com.example.cybersos.evidencevault.repository.EvidenceVaultRepository
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EvidenceDetailsActivity : AppCompatActivity() {

    private val navigationGuard = VaultNavigationGuard()
    private lateinit var repository: EvidenceVaultRepository

    private var evidenceId: String = ""
    private var currentRecord: EvidenceRecord? = null
    private var viewLogged = false

    private lateinit var iconBox: View
    private lateinit var ivTypeIcon: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var tvFileName: TextView
    private lateinit var tvDescription: TextView
    private lateinit var tvFileInfo: TextView
    private lateinit var tvEvidenceId: TextView
    private lateinit var tvIncidentInfo: TextView
    private lateinit var btnViewIncident: AppCompatButton
    private lateinit var tvSha256: TextView
    private lateinit var tvCollectionInfo: TextView
    private lateinit var tvStatusPill: TextView
    private lateinit var tvVerificationNote: TextView
    private lateinit var tvCustodySummary: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_details)

        repository = LocalEvidenceVaultRepository(this)
        evidenceId = intent.getStringExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID).orEmpty()

        bindViews()
        setupListeners()

        if (evidenceId.isBlank()) {
            Toast.makeText(this, R.string.ev_details_missing, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
        loadDetails()
    }

    private fun bindViews() {
        iconBox = findViewById(R.id.evDetailsIconBox)
        ivTypeIcon = findViewById(R.id.ivEvDetailsTypeIcon)
        tvTitle = findViewById(R.id.tvEvDetailsTitle)
        tvFileName = findViewById(R.id.tvEvDetailsFileName)
        tvDescription = findViewById(R.id.tvEvDetailsDescription)
        tvFileInfo = findViewById(R.id.tvEvDetailsFileInfo)
        tvEvidenceId = findViewById(R.id.tvEvDetailsEvidenceId)
        tvIncidentInfo = findViewById(R.id.tvEvDetailsIncidentInfo)
        btnViewIncident = findViewById(R.id.btnEvDetailsIncident)
        tvSha256 = findViewById(R.id.tvEvDetailsSha256)
        tvCollectionInfo = findViewById(R.id.tvEvDetailsCollectionInfo)
        tvStatusPill = findViewById(R.id.tvEvDetailsStatusPill)
        tvVerificationNote = findViewById(R.id.tvEvDetailsVerificationNote)
        tvCustodySummary = findViewById(R.id.tvEvDetailsCustodySummary)
    }

    private fun setupListeners() {
        findViewById<ImageButton>(R.id.btnEvDetailsBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        findViewById<View>(R.id.btnEvCopyHash).setOnClickListener {
            val hash = currentRecord?.sha256Hash ?: return@setOnClickListener
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("SHA-256", hash))
            Toast.makeText(this, R.string.ev_hash_copied, Toast.LENGTH_SHORT).show()
        }
        findViewById<AppCompatButton>(R.id.btnEvDetailsVerify).setOnClickListener {
            val id = currentRecord?.evidenceId ?: return@setOnClickListener
            val intent = Intent(this, EvidenceVerificationActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, id)
            }
            navigationGuard.navigate(this, intent)
        }
        findViewById<AppCompatButton>(R.id.btnEvDetailsHistory).setOnClickListener {
            val id = currentRecord?.evidenceId ?: return@setOnClickListener
            val intent = Intent(this, ChainOfCustodyActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_FILTER_EVIDENCE_ID, id)
            }
            navigationGuard.navigate(this, intent)
        }
        btnViewIncident.setOnClickListener {
            val incidentId = currentRecord?.incidentId
            if (incidentId.isNullOrBlank()) {
                Toast.makeText(this, R.string.ev_details_no_incident_toast, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val intent = Intent(this, IncidentManagementActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_INCIDENT_ID, incidentId)
            }
            navigationGuard.navigate(this, intent)
        }
        findViewById<AppCompatButton>(R.id.btnEvDetailsExport).setOnClickListener {
            val id = currentRecord?.evidenceId ?: return@setOnClickListener
            val intent = Intent(this, EvidenceExportActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, id)
            }
            navigationGuard.navigate(this, intent)
        }
        findViewById<AppCompatButton>(R.id.btnEvDetailsDelete).setOnClickListener {
            val record = currentRecord ?: return@setOnClickListener
            confirmDeleteEvidence(record)
        }
    }

    private fun loadDetails() {
        if (evidenceId.isBlank()) return
        lifecycleScope.launch {
            val data = withContext(Dispatchers.IO) {
                val loaded = repository.getEvidenceById(evidenceId)
                if (loaded != null && !viewLogged) {
                    repository.recordEvidenceViewed(loaded.evidenceId)
                    viewLogged = true
                }
                val incident = loaded?.incidentId?.let { repository.getIncidentById(it) }
                val custodyCount = loaded?.let { repository.getCustodyEventsForEvidence(it.evidenceId).size } ?: 0
                Triple(loaded, incident, custodyCount)
            }
            val (record, incident, custodyCount) = data
            if (record == null) {
                Toast.makeText(this@EvidenceDetailsActivity, R.string.ev_details_missing, Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            currentRecord = record
            renderRecord(record, incident, custodyCount)
        }
    }

    private fun renderRecord(
        record: EvidenceRecord,
        incident: IncidentRecord?,
        custodyCount: Int
    ) {
        EvidenceUiHelpers.bindFileTypeIcon(this, iconBox, ivTypeIcon, record.fileType)
        EvidenceUiHelpers.bindVerificationBadge(this, tvStatusPill, record.verificationStatus)

        tvTitle.text = record.displayTitle
        tvFileName.text = record.originalFileName
        tvDescription.text = record.description.ifBlank {
            getString(R.string.ev_details_no_description)
        }

        val typeText = "${EvidenceUiHelpers.fileTypeLabel(this, record.fileType)} (${record.mimeType})"
        val sizeText = EvidenceHashUtils.formatFileSize(record.fileSizeBytes)
        tvFileInfo.text = buildString {
            append("${getString(R.string.ev_details_file_name)}: ${record.originalFileName}\n")
            append("${getString(R.string.ev_details_file_type)}: $typeText\n")
            append("${getString(R.string.ev_details_file_size)}: $sizeText")
        }

        tvEvidenceId.text = record.evidenceId

        if (incident != null) {
            tvIncidentInfo.text = "${incident.incidentId} — ${incident.title}"
            btnViewIncident.visibility = View.VISIBLE
        } else {
            tvIncidentInfo.setText(R.string.ev_unassigned)
            btnViewIncident.visibility = View.GONE
        }

        tvSha256.text = record.sha256Hash

        val collectedText = EvidenceHashUtils.formatTimestamp(record.collectedAtMillis)
        tvCollectionInfo.text = buildString {
            append("${getString(R.string.ev_details_collected_at)}: $collectedText\n")
            append("${getString(R.string.ev_details_source)}: ${record.source}\n")
            append("${getString(R.string.ev_details_storage)}: ${getString(R.string.ev_details_storage_value)}")
        }

        val lastChecked = record.lastVerifiedAtMillis
        tvVerificationNote.text = if (lastChecked == null) {
            getString(R.string.ev_details_verification_never)
        } else {
            getString(R.string.ev_details_verification_last, EvidenceHashUtils.formatTimestamp(lastChecked))
        }

        tvCustodySummary.text = getString(R.string.ev_details_custody_summary, custodyCount)
    }

    private fun confirmDeleteEvidence(record: EvidenceRecord) {
        AlertDialog.Builder(this)
            .setTitle(R.string.ev_delete_confirm_title)
            .setMessage(getString(R.string.ev_delete_confirm_message, record.displayTitle))
            .setNegativeButton(R.string.ev_action_cancel, null)
            .setPositiveButton(R.string.ev_delete_confirm_btn) { _, _ ->
                lifecycleScope.launch {
                    val deleted = withContext(Dispatchers.IO) {
                        repository.deleteEvidence(
                            evidenceId = record.evidenceId,
                            reason = "User confirmed local removal of evidence record."
                        )
                    }
                    if (deleted) {
                        Toast.makeText(this@EvidenceDetailsActivity, R.string.ev_delete_success, Toast.LENGTH_SHORT).show()
                        finish()
                    }
                }
            }
            .show()
    }
}
