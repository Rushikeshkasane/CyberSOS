package com.example.cybersos.evidencevault.ui

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.EvidenceFileType
import com.example.cybersos.evidencevault.model.IncidentRecord
import com.example.cybersos.evidencevault.model.SelectedFileInfo
import com.example.cybersos.evidencevault.repository.EvidenceVaultRepository
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AddEvidenceActivity : AppCompatActivity() {

    private lateinit var repository: EvidenceVaultRepository

    private var selectedFile: SelectedFileInfo? = null
    private var incidents: List<IncidentRecord> = emptyList()
    private var isBusy = false

    private lateinit var btnBrowseFiles: AppCompatButton
    private lateinit var cardSelectedFile: View
    private lateinit var iconBox: View
    private lateinit var ivFileIcon: ImageView
    private lateinit var tvFileName: TextView
    private lateinit var tvFileMeta: TextView
    private lateinit var layoutPreview: View
    private lateinit var ivPreview: ImageView
    private lateinit var etTitle: EditText
    private lateinit var spinnerIncident: Spinner
    private lateinit var etSource: EditText
    private lateinit var etDescription: EditText
    private lateinit var layoutProgress: View
    private lateinit var tvError: TextView
    private lateinit var btnCancel: AppCompatButton
    private lateinit var btnSaveEvidence: AppCompatButton

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            handleSelectedUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_add)

        repository = LocalEvidenceVaultRepository(this)
        bindViews()
        setupListeners()
        loadIncidents()
    }

    override fun onResume() {
        super.onResume()
        loadIncidents()
    }

    private fun bindViews() {
        btnBrowseFiles = findViewById(R.id.btnEvBrowseFiles)
        cardSelectedFile = findViewById(R.id.cardEvSelectedFile)
        iconBox = findViewById(R.id.evSelectedFileIconBox)
        ivFileIcon = findViewById(R.id.ivEvSelectedFileIcon)
        tvFileName = findViewById(R.id.tvEvSelectedFileName)
        tvFileMeta = findViewById(R.id.tvEvSelectedFileMeta)
        layoutPreview = findViewById(R.id.layoutEvPreviewContainer)
        ivPreview = findViewById(R.id.ivEvFilePreview)
        etTitle = findViewById(R.id.etEvTitle)
        spinnerIncident = findViewById(R.id.spinnerEvIncident)
        etSource = findViewById(R.id.etEvSource)
        etDescription = findViewById(R.id.etEvDescription)
        layoutProgress = findViewById(R.id.layoutEvAddProgress)
        tvError = findViewById(R.id.tvEvAddError)
        btnCancel = findViewById(R.id.btnEvCancelAdd)
        btnSaveEvidence = findViewById(R.id.btnEvSaveEvidence)
    }

    private fun setupListeners() {
        findViewById<ImageButton>(R.id.btnEvAddBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        btnCancel.setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        btnBrowseFiles.setOnClickListener {
            launchFilePicker()
        }
        findViewById<TextView>(R.id.btnEvAddQuickIncident).setOnClickListener {
            startActivity(Intent(this, IncidentManagementActivity::class.java))
        }
        btnSaveEvidence.setOnClickListener {
            prepareConfirmation()
        }
    }

    private fun launchFilePicker() {
        tvError.visibility = View.GONE
        openDocumentLauncher.launch(
            arrayOf(
                "image/png",
                "image/jpeg",
                "application/pdf",
                "application/msword",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "text/plain",
                "*/*"
            )
        )
    }

    private fun handleSelectedUri(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Some providers do not support persistable grants; bytes are copied on save
        }

        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) {
                EvidenceHashUtils.inspectSelectedUri(this@AddEvidenceActivity, uri)
            }
            selectedFile = info
            renderSelectedFile(info, uri)
        }
    }

    private fun renderSelectedFile(info: SelectedFileInfo, uri: Uri) {
        tvError.visibility = View.GONE
        cardSelectedFile.visibility = View.VISIBLE
        btnBrowseFiles.setText(R.string.ev_btn_change_file)
        btnSaveEvidence.isEnabled = true

        EvidenceUiHelpers.bindFileTypeIcon(this, iconBox, ivFileIcon, info.fileType)
        tvFileName.text = info.displayName
        val typeLabel = EvidenceUiHelpers.fileTypeLabel(this, info.fileType)
        val sizeLabel = EvidenceHashUtils.formatFileSize(info.sizeBytes)
        tvFileMeta.text = "$typeLabel (${info.mimeType}) • $sizeLabel"

        if (info.fileType == EvidenceFileType.IMAGE) {
            layoutPreview.visibility = View.VISIBLE
            ivPreview.setImageURI(null)
            ivPreview.setImageURI(uri)
        } else {
            layoutPreview.visibility = View.GONE
            ivPreview.setImageDrawable(null)
        }
    }

    private fun loadIncidents() {
        val currentSelectionId = getSelectedIncidentId()
        lifecycleScope.launch {
            incidents = withContext(Dispatchers.IO) { repository.getAllIncidents() }
            val labels = mutableListOf(getString(R.string.ev_unassigned))
            incidents.forEach { incident ->
                labels.add("${incident.incidentId} — ${incident.title}")
            }
            val adapter = ArrayAdapter(
                this@AddEvidenceActivity,
                android.R.layout.simple_spinner_item,
                labels
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            spinnerIncident.adapter = adapter
            if (!currentSelectionId.isNullOrBlank()) {
                val index = incidents.indexOfFirst { it.incidentId == currentSelectionId }
                if (index >= 0) spinnerIncident.setSelection(index + 1)
            }
        }
    }

    private fun getSelectedIncidentId(): String? {
        val pos = spinnerIncident.selectedItemPosition
        return if (pos > 0 && pos - 1 < incidents.size) {
            incidents[pos - 1].incidentId
        } else {
            null
        }
    }

    private fun prepareConfirmation() {
        if (isBusy) return
        val fileInfo = selectedFile
        if (fileInfo == null) {
            showError(getString(R.string.ev_add_error_no_file))
            return
        }

        val title = etTitle.text.toString().trim()
        val source = etSource.text.toString().trim().ifBlank { "Device File Picker" }
        val description = etDescription.text.toString().trim()
        val incidentId = getSelectedIncidentId()
        val evidenceId = EvidenceHashUtils.generateEvidenceId()

        setBusy(true)
        lifecycleScope.launch {
            val sha256 = withContext(Dispatchers.IO) {
                EvidenceHashUtils.computeSha256(
                    this@AddEvidenceActivity,
                    Uri.parse(fileInfo.uriString)
                )
            }
            setBusy(false)

            if (sha256 == null) {
                showError(getString(R.string.ev_add_error_read))
                return@launch
            }

            showConfirmationDialog(
                fileInfo = fileInfo,
                evidenceId = evidenceId,
                title = title,
                sha256 = sha256,
                incidentId = incidentId,
                source = source,
                description = description
            )
        }
    }

    private fun showConfirmationDialog(
        fileInfo: SelectedFileInfo,
        evidenceId: String,
        title: String,
        sha256: String,
        incidentId: String?,
        source: String,
        description: String
    ) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_ev_confirm_save, null)
        dialogView.findViewById<TextView>(R.id.tvConfirmEvidenceId).text = evidenceId

        val typeLabel = EvidenceUiHelpers.fileTypeLabel(this, fileInfo.fileType)
        val sizeLabel = EvidenceHashUtils.formatFileSize(fileInfo.sizeBytes)
        val incidentLabel = incidentId ?: getString(R.string.ev_unassigned)
        val displayTitle = title.ifBlank { fileInfo.displayName }
        val summary = buildString {
            append("Title: $displayTitle\n")
            append("${getString(R.string.ev_add_label_name)}: ${fileInfo.displayName}\n")
            append("${getString(R.string.ev_add_label_type)}: $typeLabel\n")
            append("${getString(R.string.ev_add_label_size)}: $sizeLabel\n")
            append("${getString(R.string.ev_details_incident_id)}: $incidentLabel\n")
            append("${getString(R.string.ev_details_source)}: $source")
            if (description.isNotBlank()) {
                append("\n${getString(R.string.ev_add_desc_label)}: $description")
            }
        }
        dialogView.findViewById<TextView>(R.id.tvConfirmSummary).text = summary
        dialogView.findViewById<TextView>(R.id.tvConfirmSha256).text = sha256

        AlertDialog.Builder(this)
            .setView(dialogView)
            .setNegativeButton(R.string.ev_action_cancel, null)
            .setPositiveButton(R.string.ev_confirm_save_btn) { _, _ ->
                commitEvidence(fileInfo, evidenceId, title, sha256, description, incidentId, source)
            }
            .show()
    }

    private fun commitEvidence(
        fileInfo: SelectedFileInfo,
        evidenceId: String,
        title: String,
        sha256: String,
        description: String,
        incidentId: String?,
        source: String
    ) {
        setBusy(true)
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                repository.saveEvidence(
                    selectedFile = fileInfo,
                    evidenceId = evidenceId,
                    title = title,
                    precomputedHash = sha256,
                    description = description,
                    incidentId = incidentId,
                    source = source
                )
            }
            setBusy(false)

            if (saved == null) {
                showError(getString(R.string.ev_add_error_save))
                return@launch
            }

            Toast.makeText(
                this@AddEvidenceActivity,
                getString(R.string.ev_add_saved_toast, saved.evidenceId),
                Toast.LENGTH_LONG
            ).show()

            val intent = Intent(this@AddEvidenceActivity, EvidenceDetailsActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, saved.evidenceId)
            }
            startActivity(intent)
            finish()
        }
    }

    private fun setBusy(busy: Boolean) {
        isBusy = busy
        layoutProgress.visibility = if (busy) View.VISIBLE else View.GONE
        btnSaveEvidence.isEnabled = !busy && selectedFile != null
        btnBrowseFiles.isEnabled = !busy
        btnCancel.isEnabled = !busy
    }

    private fun showError(message: String) {
        tvError.text = message
        tvError.visibility = View.VISIBLE
    }
}
