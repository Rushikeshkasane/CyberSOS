package com.example.cybersos.evidencevault.ui

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.IncidentRecord
import com.example.cybersos.evidencevault.repository.EvidenceVaultRepository
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

class IncidentManagementActivity : AppCompatActivity() {

    private val navigationGuard = VaultNavigationGuard()
    private lateinit var repository: EvidenceVaultRepository
    private lateinit var incidentAdapter: IncidentListAdapter
    private lateinit var evidenceAdapter: EvidenceListAdapter

    private var activeIncidentId: String? = null
    private var activeIncident: IncidentRecord? = null

    private lateinit var tvHeaderTitle: TextView
    private lateinit var tvHeaderSubtitle: TextView
    private lateinit var layoutListContainer: View
    private lateinit var layoutDetailContainer: View
    private lateinit var rvIncidents: RecyclerView
    private lateinit var layoutEmpty: View

    private lateinit var tvDetailId: TextView
    private lateinit var tvDetailTitle: TextView
    private lateinit var tvDetailDate: TextView
    private lateinit var tvDetailDesc: TextView
    private lateinit var rvIncidentEvidence: RecyclerView
    private lateinit var tvNoEvidence: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_incidents)

        repository = LocalEvidenceVaultRepository(this)
        EvidenceVaultBottomNavigation.bind(this, VaultBottomTab.INCIDENTS, navigationGuard)

        activeIncidentId = intent.getStringExtra(EvidenceVaultExtras.EXTRA_INCIDENT_ID)

        bindViews()
        setupRecyclerViews()
        setupListeners()
        setupBackHandling()
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
        refreshView()
    }

    private fun bindViews() {
        tvHeaderTitle = findViewById(R.id.tvEvIncidentsHeaderTitle)
        tvHeaderSubtitle = findViewById(R.id.tvEvIncidentsHeaderSubtitle)
        layoutListContainer = findViewById(R.id.layoutEvIncidentList)
        layoutDetailContainer = findViewById(R.id.layoutEvIncidentDetail)
        rvIncidents = findViewById(R.id.rvEvIncidents)
        layoutEmpty = findViewById(R.id.layoutEvIncidentsEmpty)

        tvDetailId = findViewById(R.id.tvEvDetailIncidentId)
        tvDetailTitle = findViewById(R.id.tvEvDetailIncidentTitle)
        tvDetailDate = findViewById(R.id.tvEvDetailIncidentDate)
        tvDetailDesc = findViewById(R.id.tvEvDetailIncidentDesc)
        rvIncidentEvidence = findViewById(R.id.rvEvIncidentEvidence)
        tvNoEvidence = findViewById(R.id.tvEvIncidentNoEvidence)
    }

    private fun setupRecyclerViews() {
        incidentAdapter = IncidentListAdapter { item ->
            activeIncidentId = item.incident.incidentId
            refreshView()
        }
        rvIncidents.layoutManager = LinearLayoutManager(this)
        rvIncidents.adapter = incidentAdapter

        evidenceAdapter = EvidenceListAdapter { record ->
            val intent = Intent(this, EvidenceDetailsActivity::class.java).apply {
                putExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID, record.evidenceId)
            }
            navigationGuard.navigate(this, intent)
        }
        rvIncidentEvidence.layoutManager = LinearLayoutManager(this)
        rvIncidentEvidence.adapter = evidenceAdapter
    }

    private fun setupListeners() {
        findViewById<ImageButton>(R.id.btnEvIncidentsBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        findViewById<AppCompatButton>(R.id.btnEvNewIncidentTop).setOnClickListener {
            showCreateIncidentDialog()
        }
        findViewById<AppCompatButton>(R.id.btnEvEmptyNewIncident).setOnClickListener {
            showCreateIncidentDialog()
        }
        findViewById<AppCompatButton>(R.id.btnEvAssociateEvidence).setOnClickListener {
            val incident = activeIncident ?: return@setOnClickListener
            showAssociateEvidenceDialog(incident.incidentId)
        }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeIncidentId != null && intent.getStringExtra(EvidenceVaultExtras.EXTRA_INCIDENT_ID).isNullOrBlank()) {
                    activeIncidentId = null
                    activeIncident = null
                    refreshView()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun refreshView() {
        val selectedId = activeIncidentId
        if (selectedId.isNullOrBlank()) {
            showIncidentList()
        } else {
            showIncidentDetail(selectedId)
        }
    }

    private fun showIncidentList() {
        tvHeaderTitle.setText(R.string.ev_incidents_title)
        tvHeaderSubtitle.setText(R.string.ev_incidents_subtitle)
        layoutDetailContainer.visibility = View.GONE
        layoutListContainer.visibility = View.VISIBLE

        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { repository.getAllIncidentsWithCounts() }
            incidentAdapter.submitList(items)
            if (items.isEmpty()) {
                rvIncidents.visibility = View.GONE
                layoutEmpty.visibility = View.VISIBLE
            } else {
                rvIncidents.visibility = View.VISIBLE
                layoutEmpty.visibility = View.GONE
            }
        }
    }

    private fun showIncidentDetail(incidentId: String) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val incident = repository.getIncidentById(incidentId)
                val evidence = if (incident != null) {
                    repository.getEvidenceForIncident(incident.incidentId)
                } else {
                    emptyList()
                }
                Pair(incident, evidence)
            }
            val (incident, evidence) = result
            if (incident == null) {
                activeIncidentId = null
                showIncidentList()
                return@launch
            }

            activeIncident = incident
            tvHeaderTitle.setText(R.string.ev_incident_detail_title)
            tvHeaderSubtitle.text = incident.incidentId
            layoutListContainer.visibility = View.GONE
            layoutDetailContainer.visibility = View.VISIBLE

            tvDetailId.text = incident.incidentId
            tvDetailTitle.text = incident.title
            tvDetailDate.text = EvidenceHashUtils.formatDateOnly(incident.incidentDateMillis)
            tvDetailDesc.text = incident.description.ifBlank {
                getString(R.string.ev_details_no_description)
            }

            evidenceAdapter.submitList(evidence)
            if (evidence.isEmpty()) {
                rvIncidentEvidence.visibility = View.GONE
                tvNoEvidence.visibility = View.VISIBLE
            } else {
                rvIncidentEvidence.visibility = View.VISIBLE
                tvNoEvidence.visibility = View.GONE
            }
        }
    }

    private fun showCreateIncidentDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_ev_create_incident, null)
        val etId = view.findViewById<EditText>(R.id.etIncidentId)
        val etTitle = view.findViewById<EditText>(R.id.etIncidentTitle)
        val etDesc = view.findViewById<EditText>(R.id.etIncidentDescription)
        val tvDate = view.findViewById<TextView>(R.id.tvIncidentDateValue)
        val btnPickDate = view.findViewById<View>(R.id.btnPickIncidentDate)
        val tvError = view.findViewById<TextView>(R.id.tvIncidentDialogError)

        var selectedDateMillis = System.currentTimeMillis()
        etId.setText(EvidenceHashUtils.generateIncidentId(selectedDateMillis))
        tvDate.text = EvidenceHashUtils.formatDateOnly(selectedDateMillis)

        btnPickDate.setOnClickListener {
            val cal = Calendar.getInstance().apply { timeInMillis = selectedDateMillis }
            DatePickerDialog(
                this,
                { _, year, month, day ->
                    val picked = Calendar.getInstance().apply {
                        set(Calendar.YEAR, year)
                        set(Calendar.MONTH, month)
                        set(Calendar.DAY_OF_MONTH, day)
                    }
                    selectedDateMillis = picked.timeInMillis
                    tvDate.text = EvidenceHashUtils.formatDateOnly(selectedDateMillis)
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setNegativeButton(R.string.ev_action_cancel, null)
            .setPositiveButton(R.string.ev_incident_create_btn, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val id = etId.text.toString().trim()
                val title = etTitle.text.toString().trim()
                val desc = etDesc.text.toString().trim()

                when {
                    id.isBlank() -> {
                        tvError.setText(R.string.ev_incident_id_required)
                        tvError.visibility = View.VISIBLE
                    }
                    title.isBlank() -> {
                        tvError.setText(R.string.ev_incident_title_required)
                        tvError.visibility = View.VISIBLE
                    }
                    else -> {
                        lifecycleScope.launch {
                            val exists = withContext(Dispatchers.IO) {
                                repository.getIncidentById(id) != null
                            }
                            if (exists) {
                                tvError.setText(R.string.ev_incident_id_exists)
                                tvError.visibility = View.VISIBLE
                                return@launch
                            }
                            withContext(Dispatchers.IO) {
                                repository.createIncident(id, title, desc, selectedDateMillis)
                            }
                            dialog.dismiss()
                            Toast.makeText(
                                this@IncidentManagementActivity,
                                getString(R.string.ev_incident_created_toast, id),
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshView()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showAssociateEvidenceDialog(incidentId: String) {
        lifecycleScope.launch {
            val allEvidence = withContext(Dispatchers.IO) { repository.getAllEvidence() }
            if (allEvidence.isEmpty()) {
                Toast.makeText(
                    this@IncidentManagementActivity,
                    R.string.ev_incident_associate_empty,
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            val labels = allEvidence.map { "${it.evidenceId} — ${it.originalFileName}" }.toTypedArray()
            val checked = allEvidence.map { it.incidentId == incidentId }.toBooleanArray()

            AlertDialog.Builder(this@IncidentManagementActivity)
                .setTitle(R.string.ev_incident_associate_dialog_title)
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setNegativeButton(R.string.ev_action_cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            allEvidence.forEachIndexed { index, record ->
                                val shouldLink = checked[index]
                                if (shouldLink && record.incidentId != incidentId) {
                                    repository.setEvidenceIncident(record.evidenceId, incidentId)
                                } else if (!shouldLink && record.incidentId == incidentId) {
                                    repository.setEvidenceIncident(record.evidenceId, null)
                                }
                            }
                        }
                        Toast.makeText(
                            this@IncidentManagementActivity,
                            R.string.ev_incident_associate_saved,
                            Toast.LENGTH_SHORT
                        ).show()
                        showIncidentDetail(incidentId)
                    }
                }
                .show()
        }
    }
}
