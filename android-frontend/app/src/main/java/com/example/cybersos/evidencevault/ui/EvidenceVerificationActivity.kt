package com.example.cybersos.evidencevault.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.VerificationResult
import com.example.cybersos.evidencevault.model.VerificationStatus
import com.example.cybersos.evidencevault.repository.EvidenceVaultRepository
import com.example.cybersos.evidencevault.repository.LocalEvidenceVaultRepository
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EvidenceVerificationActivity : AppCompatActivity() {

    private val repository: EvidenceVaultRepository by lazy(LazyThreadSafetyMode.NONE) {
        LocalEvidenceVaultRepository(this)
    }
    private var allEvidence: List<EvidenceRecord> = emptyList()
    private var selectedRecord: EvidenceRecord? = null
    private var preselectedId: String = ""

    private lateinit var cardEmpty: View
    private lateinit var layoutContent: View
    private lateinit var spinnerItem: Spinner
    private lateinit var tvSelectedMeta: TextView
    private lateinit var tvOriginalHash: TextView
    private lateinit var tvCalculatedHash: TextView
    private lateinit var layoutProgress: View
    private lateinit var cardResult: View
    private lateinit var ivResultIcon: ImageView
    private lateinit var tvResultTitle: TextView
    private lateinit var tvResultMessage: TextView
    private lateinit var tvResultMeta: TextView
    private lateinit var btnRunVerify: AppCompatButton
    private lateinit var btnCompareExternal: AppCompatButton

    private val externalPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runExternalVerification(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ev_verification)

        preselectedId = intent.getStringExtra(EvidenceVaultExtras.EXTRA_EVIDENCE_ID).orEmpty()

        bindViews()
        setupListeners()
        loadEvidenceOptions()
    }

    private fun bindViews() {
        cardEmpty = findViewById(R.id.cardEvVerifyEmpty)
        layoutContent = findViewById(R.id.layoutEvVerifyContent)
        spinnerItem = findViewById(R.id.spinnerEvVerifyItem)
        tvSelectedMeta = findViewById(R.id.tvEvVerifySelectedMeta)
        tvOriginalHash = findViewById(R.id.tvEvVerifyOriginalHash)
        tvCalculatedHash = findViewById(R.id.tvEvVerifyCalculatedHash)
        layoutProgress = findViewById(R.id.layoutEvVerifyProgress)
        cardResult = findViewById(R.id.cardEvVerifyResult)
        ivResultIcon = findViewById(R.id.ivEvVerifyResultIcon)
        tvResultTitle = findViewById(R.id.tvEvVerifyResultTitle)
        tvResultMessage = findViewById(R.id.tvEvVerifyResultMessage)
        tvResultMeta = findViewById(R.id.tvEvVerifyResultMeta)
        btnRunVerify = findViewById(R.id.btnEvRunVerify)
        btnCompareExternal = findViewById(R.id.btnEvCompareExternal)
    }

    private fun setupListeners() {
        findViewById<ImageButton>(R.id.btnEvVerifyBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        findViewById<AppCompatButton>(R.id.btnEvVerifyGoAdd).setOnClickListener {
            startActivity(Intent(this, AddEvidenceActivity::class.java))
            finish()
        }
        btnRunVerify.setOnClickListener {
            runStoredVerification()
        }
        btnCompareExternal.setOnClickListener {
            if (selectedRecord != null) {
                externalPickerLauncher.launch(arrayOf("*/*"))
            }
        }
    }

    private fun loadEvidenceOptions() {
        lifecycleScope.launch {
            allEvidence = withContext(Dispatchers.IO) { repository.getAllEvidence() }
            if (allEvidence.isEmpty()) {
                cardEmpty.visibility = View.VISIBLE
                layoutContent.visibility = View.GONE
                return@launch
            }

            cardEmpty.visibility = View.GONE
            layoutContent.visibility = View.VISIBLE

            val labels = allEvidence.map { "${it.displayTitle} (${it.evidenceId})" }
            val adapter = ArrayAdapter(
                this@EvidenceVerificationActivity,
                android.R.layout.simple_spinner_item,
                labels
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            spinnerItem.adapter = adapter

            spinnerItem.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    val record = allEvidence.getOrNull(position) ?: return
                    selectedRecord = record
                    renderSelectedRecord(record)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }

            val initialIdx = allEvidence.indexOfFirst { it.evidenceId == preselectedId }
                .takeIf { it >= 0 } ?: 0
            spinnerItem.setSelection(initialIdx)
        }
    }

    private fun renderSelectedRecord(record: EvidenceRecord) {
        tvSelectedMeta.text =
            "${record.originalFileName} • ${EvidenceUiHelpers.fileTypeLabel(this, record.fileType)} • ${EvidenceHashUtils.formatFileSize(record.fileSizeBytes)}"
        tvOriginalHash.text = record.sha256Hash

        tvCalculatedHash.setText(R.string.ev_verify_hash_pending)
        tvCalculatedHash.setTextColor(getColor(R.color.ev_text_secondary))
        cardResult.visibility = View.GONE
    }

    private fun runStoredVerification() {
        val record = selectedRecord ?: return
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                repository.verifyStoredEvidenceLocally(record.evidenceId)
            }
            setBusy(false)
            renderResult(result)
        }
    }

    private fun runExternalVerification(uri: Uri) {
        val record = selectedRecord ?: return
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                repository.verifyExternalUriAgainstEvidence(record.evidenceId, uri)
            }
            setBusy(false)
            renderResult(result)
        }
    }

    private fun renderResult(result: VerificationResult) {
        tvOriginalHash.text = result.originalHash
        if (result.calculatedHash.isNullOrBlank()) {
            tvCalculatedHash.setText(R.string.ev_status_unavailable)
            tvCalculatedHash.setTextColor(getColor(R.color.ev_text_secondary))
        } else {
            tvCalculatedHash.text = result.calculatedHash
            tvCalculatedHash.setTextColor(getColor(R.color.ev_text_primary))
        }

        cardResult.visibility = View.VISIBLE
        when (result.status) {
            VerificationStatus.MATCH -> {
                cardResult.backgroundTintList = ColorStateList.valueOf(getColor(R.color.ev_success_soft))
                ivResultIcon.setImageResource(R.drawable.ic_ev_verify)
                ivResultIcon.imageTintList = ColorStateList.valueOf(getColor(R.color.ev_success_green))
                tvResultTitle.setText(R.string.ev_verify_match_title)
                tvResultTitle.setTextColor(getColor(R.color.ev_success_green))
                tvResultMessage.setText(R.string.ev_verify_match_message)
            }
            VerificationStatus.MISMATCH -> {
                cardResult.backgroundTintList = ColorStateList.valueOf(getColor(R.color.ev_danger_soft))
                ivResultIcon.setImageResource(R.drawable.ic_warning)
                ivResultIcon.imageTintList = ColorStateList.valueOf(getColor(R.color.ev_danger_red))
                tvResultTitle.setText(R.string.ev_verify_mismatch_title)
                tvResultTitle.setTextColor(getColor(R.color.ev_danger_red))
                tvResultMessage.setText(R.string.ev_verify_mismatch_message)
            }
            else -> {
                // Neutral styling for unavailable or not performed
                cardResult.backgroundTintList = ColorStateList.valueOf(getColor(R.color.ev_neutral_soft))
                ivResultIcon.setImageResource(R.drawable.ic_ev_info)
                ivResultIcon.imageTintList = ColorStateList.valueOf(getColor(R.color.ev_text_secondary))
                tvResultTitle.setText(R.string.ev_verify_unavailable_title)
                tvResultTitle.setTextColor(getColor(R.color.ev_text_primary))
                tvResultMessage.setText(R.string.ev_verify_unavailable_message)
            }
        }

        val scopeLabel = if (result.isLocalVerification) "Local Check" else "Server Check"
        tvResultMeta.text = "$scopeLabel • ${result.sourceLabel} • ${EvidenceHashUtils.formatTimestamp(result.checkedAtMillis)}"
    }

    private fun setBusy(busy: Boolean) {
        layoutProgress.visibility = if (busy) View.VISIBLE else View.GONE
        btnRunVerify.isEnabled = !busy
        btnCompareExternal.isEnabled = !busy
        spinnerItem.isEnabled = !busy
    }
}
