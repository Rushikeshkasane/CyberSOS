package com.example.cybersos.evidencevault.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.SelectedFileInfo
import com.example.cybersos.evidencevault.model.IncidentRecord
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AddEvidenceActivity : AppCompatActivity() {

    private var selectedFile: SelectedFileInfo? = null
    private var isBusy = false

    private lateinit var selectedFileCard: View
    private lateinit var iconBox: View
    private lateinit var fileIcon: ImageView
    private lateinit var fileName: TextView
    private lateinit var fileMeta: TextView
    private lateinit var errorMessage: TextView
    private lateinit var progress: View
    private lateinit var chooseFile: AppCompatButton
    private lateinit var saveEvidence: AppCompatButton
    private lateinit var titleInput: EditText
    private lateinit var descriptionInput: EditText
    private lateinit var sourceInput: EditText
    private lateinit var incidentSpinner: Spinner
    private var incidents: List<IncidentRecord> = emptyList()

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) handleSelectedUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_add)
        selectedFileCard = findViewById(R.id.cardEvSelectedFile)
        iconBox = findViewById(R.id.evSelectedFileIconBox)
        fileIcon = findViewById(R.id.ivEvSelectedFileIcon)
        fileName = findViewById(R.id.tvEvSelectedFileName)
        fileMeta = findViewById(R.id.tvEvSelectedFileMeta)
        errorMessage = findViewById(R.id.tvEvAddError)
        progress = findViewById(R.id.layoutEvAddProgress)
        chooseFile = findViewById(R.id.btnEvBrowseFiles)
        saveEvidence = findViewById(R.id.btnEvSaveEvidence)
        titleInput = findViewById(R.id.etEvTitle)
        descriptionInput = findViewById(R.id.etEvDescription)
        sourceInput = findViewById(R.id.etEvSource)
        incidentSpinner = findViewById(R.id.spinnerEvAddIncident)
        loadIncidents()

        findViewById<ImageButton>(R.id.btnEvAddBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        findViewById<AppCompatButton>(R.id.btnEvCancelAdd).setOnClickListener {
            finish()
        }
        findViewById<TextView>(R.id.btnEvAddCreateIncident).setOnClickListener {
            EvidenceIncidentDialogs.createIncident(this) { incident ->
                loadIncidents(selectIncidentId = incident.incidentId)
            }
        }
        chooseFile.setOnClickListener { launchFilePicker() }
        saveEvidence.setOnClickListener { saveSelectedEvidence() }
    }

    private fun launchFilePicker() {
        errorMessage.visibility = View.GONE
        openDocumentLauncher.launch(arrayOf("*/*"))
    }

    private fun handleSelectedUri(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // The chosen file is copied into app storage before this screen closes.
        }

        lifecycleScope.launch {
            try {
                val info = withContext(Dispatchers.IO) {
                    EvidenceHashUtils.inspectSelectedUri(this@AddEvidenceActivity, uri)
                }
                selectedFile = info
                selectedFileCard.visibility = View.VISIBLE
                EvidenceUiHelpers.bindFileTypeIcon(this@AddEvidenceActivity, iconBox, fileIcon, info.fileType)
                fileName.text = info.displayName
                fileMeta.text = "${EvidenceUiHelpers.fileTypeLabel(this@AddEvidenceActivity, info.fileType)} • " +
                    EvidenceHashUtils.formatFileSize(info.sizeBytes)
                chooseFile.setText(R.string.ev_btn_change_file)
                saveEvidence.isEnabled = true
                errorMessage.visibility = View.GONE
            } catch (error: Exception) {
                Log.e(TAG, "Unable to inspect selected evidence file", error)
                showError(getString(R.string.ev_add_error_read))
            }
        }
    }

    private fun saveSelectedEvidence() {
        if (isBusy) return
        val file = selectedFile
        if (file == null) {
            showError(getString(R.string.ev_add_error_no_file))
            return
        }

        val title = titleInput.text.toString().trim()
        val description = descriptionInput.text.toString().trim()
        val source = sourceInput.text.toString().trim()
        val selectedIncident = incidents.getOrNull(incidentSpinner.selectedItemPosition - 1)
        setBusy(true)
        lifecycleScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    LocalEvidenceVaultRepository(this@AddEvidenceActivity).saveEvidence(
                        selectedFile = file,
                        evidenceId = EvidenceHashUtils.generateEvidenceId(),
                        title = title,
                        precomputedHash = "",
                        description = description,
                        incidentId = selectedIncident?.incidentId,
                        source = source
                    )
                }

                if (saved == null) {
                    showError(getString(R.string.ev_add_error_save))
                    return@launch
                }

                Toast.makeText(
                    this@AddEvidenceActivity,
                    getString(R.string.ev_add_saved_toast, saved.evidenceId),
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(this@AddEvidenceActivity, EvidenceDetailsActivity::class.java).apply {
                    putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, saved.evidenceId)
                })
                finish()
            } catch (error: Exception) {
                Log.e(TAG, "Unable to save selected evidence", error)
                showError(getString(R.string.ev_add_error_save))
            } finally {
                setBusy(false)
            }
        }
    }

    private fun loadIncidents(selectIncidentId: String? = null) {
        lifecycleScope.launch {
            incidents = withContext(Dispatchers.IO) {
                LocalEvidenceVaultRepository(this@AddEvidenceActivity).getAllIncidents()
            }
            val labels = listOf(getString(R.string.ev_add_no_incident)) +
                incidents.map { "${it.title} (${it.incidentId})" }
            incidentSpinner.adapter = ArrayAdapter(
                this@AddEvidenceActivity,
                android.R.layout.simple_spinner_item,
                labels
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            selectIncidentId?.let { id ->
                val position = incidents.indexOfFirst { it.incidentId == id }
                if (position >= 0) incidentSpinner.setSelection(position + 1)
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        isBusy = busy
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        saveEvidence.isEnabled = !busy && selectedFile != null
        chooseFile.isEnabled = !busy
        findViewById<AppCompatButton>(R.id.btnEvCancelAdd).isEnabled = !busy
    }

    private fun showError(message: String) {
        errorMessage.text = message
        errorMessage.visibility = View.VISIBLE
    }

    companion object {
        private const val TAG = "AddEvidenceActivity"
    }
}
