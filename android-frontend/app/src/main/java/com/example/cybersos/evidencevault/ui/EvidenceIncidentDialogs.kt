package com.example.cybersos.evidencevault.ui

import android.text.InputType
import android.util.Log
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.IncidentRecord
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object EvidenceIncidentDialogs {

    fun createIncident(
        activity: AppCompatActivity,
        onCreated: (IncidentRecord) -> Unit
    ) {
        val padding = (20 * activity.resources.displayMetrics.density).toInt()
        val fields = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, 0)
        }
        val title = EditText(activity).apply {
            hint = activity.getString(R.string.ev_incident_name_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val description = EditText(activity).apply {
            hint = activity.getString(R.string.ev_incident_description_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 2
        }
        fields.addView(title, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        fields.addView(description, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.ev_incident_create_title)
            .setView(fields)
            .setNegativeButton(R.string.ev_action_cancel, null)
            .setPositiveButton(R.string.ev_incident_create_btn, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = title.text.toString().trim()
                if (name.isBlank()) {
                    title.error = activity.getString(R.string.ev_incident_title_required)
                    return@setOnClickListener
                }
                val incidentId = EvidenceHashUtils.generateIncidentId()
                val incidentDescription = description.text.toString().trim()
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                activity.lifecycleScope.launch {
                    try {
                        val incident = withContext(Dispatchers.IO) {
                            LocalEvidenceVaultRepository(activity).createIncident(
                                incidentId = incidentId,
                                title = name,
                                description = incidentDescription,
                                incidentDateMillis = System.currentTimeMillis()
                            )
                        }
                        dialog.dismiss()
                        onCreated(incident)
                    } catch (error: Exception) {
                        Log.e(TAG, "Unable to create incident", error)
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        title.error = activity.getString(R.string.ev_incident_create_failed)
                    }
                }
            }
        }
        dialog.show()
    }

    fun showAssociationChooser(
        activity: AppCompatActivity,
        currentIncidentId: String?,
        onSelected: (String?) -> Unit,
        onCreateNew: () -> Unit
    ) {
        activity.lifecycleScope.launch {
            try {
                val incidents = withContext(Dispatchers.IO) {
                    LocalEvidenceVaultRepository(activity).getAllIncidents()
                }
                val labels = listOf(activity.getString(R.string.ev_add_no_incident)) +
                    incidents.map { "${it.title} (${it.incidentId})" } +
                    activity.getString(R.string.ev_add_create_incident_link)
                val currentIndex = incidents.indexOfFirst { it.incidentId == currentIncidentId }
                    .let { if (it < 0) 0 else it + 1 }
                AlertDialog.Builder(activity)
                    .setTitle(R.string.ev_details_section_incident)
                    .setSingleChoiceItems(labels.toTypedArray(), currentIndex) { dialog, which ->
                        when {
                            which == 0 -> onSelected(null)
                            which == labels.lastIndex -> onCreateNew()
                            else -> onSelected(incidents[which - 1].incidentId)
                        }
                        dialog.dismiss()
                    }
                    .setNegativeButton(R.string.ev_action_cancel, null)
                    .show()
            } catch (error: Exception) {
                Log.e(TAG, "Unable to load incidents for evidence", error)
            }
        }
    }

    private const val TAG = "EvidenceIncidentDialogs"
}
