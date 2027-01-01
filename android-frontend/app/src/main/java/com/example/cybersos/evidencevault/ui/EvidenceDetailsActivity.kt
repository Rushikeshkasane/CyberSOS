package com.example.cybersos.evidencevault.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.VerificationStatus
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EvidenceDetailsActivity : AppCompatActivity() {

    private var evidenceId: String = ""
    private var currentRecord: EvidenceRecord? = null
    private var viewLogged = false

    private lateinit var iconBox: View
    private lateinit var fileIcon: ImageView
    private lateinit var title: TextView
    private lateinit var fileName: TextView
    private lateinit var evidenceIdView: TextView
    private lateinit var fileType: TextView
    private lateinit var fileSize: TextView
    private lateinit var dateAdded: TextView
    private lateinit var hash: TextView
    private lateinit var status: TextView
    private lateinit var verifyButton: AppCompatButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_details)
        evidenceId = intent.getStringExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID).orEmpty()

        iconBox = findViewById(R.id.evDetailsIconBox)
        fileIcon = findViewById(R.id.ivEvDetailsTypeIcon)
        title = findViewById(R.id.tvEvDetailsTitle)
        fileName = findViewById(R.id.tvEvDetailsFileName)
        evidenceIdView = findViewById(R.id.tvEvDetailsEvidenceId)
        fileType = findViewById(R.id.tvEvDetailsFileType)
        fileSize = findViewById(R.id.tvEvDetailsFileSize)
        dateAdded = findViewById(R.id.tvEvDetailsDateAdded)
        hash = findViewById(R.id.tvEvDetailsSha256)
        status = findViewById(R.id.tvEvDetailsStatus)
        verifyButton = findViewById(R.id.btnEvDetailsVerify)

        findViewById<ImageButton>(R.id.btnEvDetailsBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        findViewById<View>(R.id.btnEvCopyHash).setOnClickListener { copyHash() }
        verifyButton.setOnClickListener {
            startActivity(Intent(this, EvidenceVerificationActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, evidenceId)
            })
        }
        findViewById<View>(R.id.btnEvDetailsIncident).setOnClickListener {
            val incidentId = currentRecord?.incidentId ?: return@setOnClickListener
            startActivity(Intent(this, IncidentManagementActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_INCIDENT_ID, incidentId)
            })
        }
        findViewById<View>(R.id.btnEvDetailsChangeIncident).setOnClickListener {
            val record = currentRecord ?: return@setOnClickListener
            EvidenceIncidentDialogs.showAssociationChooser(
                activity = this,
                currentIncidentId = record.incidentId,
                onSelected = { incidentId -> updateIncidentAssociation(incidentId) },
                onCreateNew = {
                    EvidenceIncidentDialogs.createIncident(this) { incident ->
                        updateIncidentAssociation(incident.incidentId)
                    }
                }
            )
        }
        findViewById<View>(R.id.btnEvDetailsEdit).setOnClickListener {
            currentRecord?.let(::showEditDetailsDialog)
        }
        findViewById<View>(R.id.btnEvDetailsTimeline).setOnClickListener {
            startActivity(Intent(this, EvidenceHistoryActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_FILTER_EVIDENCE_ID, evidenceId)
            })
        }
        findViewById<View>(R.id.btnEvDetailsExport).setOnClickListener {
            startActivity(Intent(this, EvidenceExportActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, evidenceId)
            })
        }

        if (evidenceId.isBlank()) {
            Toast.makeText(this, R.string.ev_details_missing, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        loadDetails()
    }

    private fun loadDetails() {
        if (evidenceId.isBlank()) return
        lifecycleScope.launch {
            try {
                val details = withContext(Dispatchers.IO) {
                    val repository = LocalEvidenceVaultRepository(this@EvidenceDetailsActivity)
                    val record = repository.getEvidenceById(evidenceId)
                    record?.also {
                        if (!viewLogged) {
                            repository.recordEvidenceViewed(it.evidenceId)
                            viewLogged = true
                        }
                    }
                    Triple(
                        record,
                        record?.incidentId?.let(repository::getIncidentById),
                        repository.getCustodyEventsForEvidence(evidenceId).size
                    )
                }
                val record = details.first
                if (record == null) {
                    Toast.makeText(this@EvidenceDetailsActivity, R.string.ev_details_missing, Toast.LENGTH_SHORT).show()
                    finish()
                    return@launch
                }
                currentRecord = record
                renderRecord(record, details.second, details.third)
            } catch (error: Exception) {
                Log.e(TAG, "Unable to load evidence details", error)
                Toast.makeText(this@EvidenceDetailsActivity, R.string.ev_details_load_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun renderRecord(
        record: EvidenceRecord,
        incident: com.example.cybersos.evidencevault.model.IncidentRecord?,
        activityCount: Int
    ) {
        EvidenceUiHelpers.bindFileTypeIcon(this, iconBox, fileIcon, record.fileType)
        title.text = record.displayTitle
        fileName.text = record.originalFileName
        evidenceIdView.text = record.evidenceId
        fileType.text = getString(
            R.string.ev_details_file_type_and_mime,
            EvidenceUiHelpers.fileTypeLabel(this, record.fileType),
            record.mimeType
        )
        fileSize.text = EvidenceHashUtils.formatFileSize(record.fileSizeBytes)
        findViewById<TextView>(R.id.tvEvDetailsSource).text =
            record.source.ifBlank { getString(R.string.ev_details_no_description) }
        findViewById<TextView>(R.id.tvEvDetailsDescription).text =
            record.description.ifBlank { getString(R.string.ev_details_no_description) }
        dateAdded.text = EvidenceHashUtils.formatTimestamp(record.collectedAtMillis)
        hash.text = record.sha256Hash
        renderStatus(record.verificationStatus)
        val incidentView = findViewById<TextView>(R.id.tvEvDetailsIncident)
        val incidentButton = findViewById<View>(R.id.btnEvDetailsIncident)
        if (incident != null) {
            incidentView.text = getString(
                R.string.ev_details_incident_value,
                incident.title,
                incident.incidentId
            )
            incidentButton.visibility = View.VISIBLE
        } else {
            incidentView.setText(
                if (record.incidentId.isNullOrBlank()) {
                    R.string.ev_details_no_incident_toast
                } else {
                    R.string.ev_details_missing
                }
            )
            incidentButton.visibility = View.GONE
        }
        findViewById<TextView>(R.id.btnEvDetailsChangeIncident).setText(
            if (record.incidentId.isNullOrBlank()) R.string.ev_add_create_incident_link
            else R.string.ev_action_change_incident
        )
        findViewById<TextView>(R.id.tvEvDetailsActivitySummary).text =
            getString(R.string.ev_details_custody_summary, activityCount)
    }

    private fun copyHash() {
        val value = currentRecord?.sha256Hash ?: return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            Toast.makeText(this, R.string.ev_copy_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("SHA-256", value))
        Toast.makeText(this, R.string.ev_hash_copied, Toast.LENGTH_SHORT).show()
    }

    private fun showEditDetailsDialog(record: EvidenceRecord) {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, 0)
        }
        val titleInput = EditText(this).apply {
            setText(record.title)
            hint = getString(R.string.ev_add_title_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val descriptionInput = EditText(this).apply {
            setText(record.description)
            hint = getString(R.string.ev_add_desc_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 2
        }
        fields.addView(titleInput)
        fields.addView(descriptionInput)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.ev_action_edit_details)
            .setView(fields)
            .setNegativeButton(R.string.ev_action_cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val titleValue = titleInput.text.toString().trim()
                if (titleValue.isBlank()) {
                    titleInput.error = getString(R.string.ev_incident_title_required)
                    return@setOnClickListener
                }
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            LocalEvidenceVaultRepository(this@EvidenceDetailsActivity)
                                .updateEvidenceDetails(
                                    evidenceId = record.evidenceId,
                                    title = titleValue,
                                    description = descriptionInput.text.toString()
                                )
                        }
                        dialog.dismiss()
                        loadDetails()
                    } catch (error: Exception) {
                        Log.e(TAG, "Unable to update evidence details", error)
                        Toast.makeText(
                            this@EvidenceDetailsActivity,
                            R.string.ev_details_load_error,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun updateIncidentAssociation(incidentId: String?) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    LocalEvidenceVaultRepository(this@EvidenceDetailsActivity)
                        .setEvidenceIncident(evidenceId, incidentId)
                }
                loadDetails()
            } catch (error: Exception) {
                Log.e(TAG, "Unable to change evidence incident association", error)
                Toast.makeText(
                    this@EvidenceDetailsActivity,
                    R.string.ev_details_load_error,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun renderStatus(value: VerificationStatus) {
        val (message, textColor, backgroundColor) = when (value) {
            VerificationStatus.MATCH -> Triple(
                R.string.ev_details_status_match,
                R.color.ev_success_green,
                R.color.ev_success_soft
            )
            VerificationStatus.MISMATCH -> Triple(
                R.string.ev_details_status_mismatch,
                R.color.ev_danger_red,
                R.color.ev_danger_soft
            )
            VerificationStatus.UNAVAILABLE -> Triple(
                R.string.ev_details_status_unavailable,
                R.color.ev_text_secondary,
                R.color.ev_neutral_soft
            )
            VerificationStatus.NOT_VERIFIED -> Triple(
                R.string.ev_details_status_not_verified,
                R.color.ev_text_secondary,
                R.color.ev_neutral_soft
            )
        }
        status.setText(message)
        status.setTextColor(getColor(textColor))
        status.backgroundTintList =
            android.content.res.ColorStateList.valueOf(getColor(backgroundColor))
    }

    companion object {
        private const val TAG = "EvidenceDetailsActivity"
    }
}
