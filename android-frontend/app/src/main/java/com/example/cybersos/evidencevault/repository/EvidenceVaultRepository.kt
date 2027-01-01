package com.example.cybersos.evidencevault.repository

import android.content.Context
import android.net.Uri
import com.example.cybersos.evidencevault.model.CustodyActionType
import com.example.cybersos.evidencevault.model.CustodyEvent
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.IncidentRecord
import com.example.cybersos.evidencevault.model.IncidentWithCount
import com.example.cybersos.evidencevault.model.SelectedFileInfo
import com.example.cybersos.evidencevault.model.VaultSummary
import com.example.cybersos.evidencevault.model.VerificationResult
import com.example.cybersos.evidencevault.model.VerificationStatus
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import java.io.File

/**
 * Modular repository abstraction for the Digital Evidence Vault.
 * Local storage is implemented via Room + app-private original byte storage.
 * Future backend API syncing can implement this interface without changing UI screens.
 */
interface EvidenceVaultRepository {
    fun getVaultSummary(): VaultSummary
    fun getAllEvidence(): List<EvidenceRecord>
    fun getEvidenceById(evidenceId: String): EvidenceRecord?
    fun getEvidenceForIncident(incidentId: String): List<EvidenceRecord>
    fun saveEvidence(
        selectedFile: SelectedFileInfo,
        evidenceId: String,
        title: String,
        precomputedHash: String,
        description: String,
        incidentId: String?,
        source: String
    ): EvidenceRecord?
    fun updateEvidenceDetails(evidenceId: String, title: String, description: String)

    fun verifyStoredEvidenceLocally(evidenceId: String): VerificationResult
    fun verifyExternalUriAgainstEvidence(evidenceId: String, uri: Uri): VerificationResult

    fun getAllIncidentsWithCounts(): List<IncidentWithCount>
    fun getAllIncidents(): List<IncidentRecord>
    fun getIncidentById(incidentId: String): IncidentRecord?
    fun createIncident(
        incidentId: String,
        title: String,
        description: String,
        incidentDateMillis: Long
    ): IncidentRecord

    fun setEvidenceIncident(evidenceId: String, incidentId: String?)

    fun getAllCustodyEvents(): List<CustodyEvent>
    fun getCustodyEventsForEvidence(evidenceId: String): List<CustodyEvent>
    fun recordEvidenceViewed(evidenceId: String)
    fun recordEvidenceExported(evidenceIds: List<String>, formatLabel: String, detail: String)
    fun deleteEvidence(evidenceId: String, reason: String): Boolean
}

class LocalEvidenceVaultRepository(
    context: Context
) : EvidenceVaultRepository {

    private val appContext = context.applicationContext
    private val database = EvidenceVaultDatabase.getInstance(appContext)
    private val evidenceDao = database.evidenceDao()
    private val incidentDao = database.incidentDao()
    private val custodyDao = database.custodyEventDao()

    override fun getVaultSummary(): VaultSummary {
        val allEvidence = evidenceDao.getAllNewestFirst().map { it.toModel() }
        val totalIncidents = incidentDao.countAll()
        var matchCount = 0
        var mismatchCount = 0
        var unavailableCount = 0
        var notVerifiedCount = 0
        allEvidence.forEach { item ->
            when (item.verificationStatus) {
                VerificationStatus.MATCH -> matchCount++
                VerificationStatus.MISMATCH -> mismatchCount++
                VerificationStatus.UNAVAILABLE -> unavailableCount++
                VerificationStatus.NOT_VERIFIED -> notVerifiedCount++
            }
        }
        return VaultSummary(
            totalEvidence = allEvidence.size,
            totalIncidents = totalIncidents,
            matchCount = matchCount,
            mismatchCount = mismatchCount,
            unavailableCount = unavailableCount,
            notVerifiedCount = notVerifiedCount,
            recentEvidence = allEvidence.take(5)
        )
    }

    override fun getAllEvidence(): List<EvidenceRecord> {
        return evidenceDao.getAllNewestFirst().map { it.toModel() }
    }

    override fun getEvidenceById(evidenceId: String): EvidenceRecord? {
        return evidenceDao.getById(evidenceId)?.toModel()
    }

    override fun getEvidenceForIncident(incidentId: String): List<EvidenceRecord> {
        return evidenceDao.getByIncidentId(incidentId).map { it.toModel() }
    }

    override fun saveEvidence(
        selectedFile: SelectedFileInfo,
        evidenceId: String,
        title: String,
        precomputedHash: String,
        description: String,
        incidentId: String?,
        source: String
    ): EvidenceRecord? {
        val uri = Uri.parse(selectedFile.uriString)
        val copied = EvidenceHashUtils.copyOriginalBytesSafely(
            context = appContext,
            sourceUri = uri,
            evidenceId = evidenceId,
            extension = selectedFile.extension
        ) ?: return null

        val (storedFile, actualHash) = copied
        val finalHash = actualHash.ifBlank { precomputedHash }
        val collectedAt = System.currentTimeMillis()
        val record = EvidenceRecord(
            evidenceId = evidenceId,
            title = title.trim(),
            incidentId = incidentId?.takeIf { it.isNotBlank() },
            originalFileName = selectedFile.displayName,
            mimeType = selectedFile.mimeType,
            fileType = selectedFile.fileType,
            fileSizeBytes = storedFile.length().takeIf { it > 0L } ?: selectedFile.sizeBytes,
            collectedAtMillis = collectedAt,
            sha256Hash = finalHash,
            source = source.ifBlank { "Device File Picker" },
            description = description.trim(),
            storedFilePath = storedFile.absolutePath,
            sourceUri = selectedFile.uriString,
            verificationStatus = VerificationStatus.NOT_VERIFIED,
            lastVerifiedAtMillis = null,
            lastCalculatedHash = null,
            isLocalOnly = true
        )

        evidenceDao.insert(EvidenceEntity.fromModel(record))
        appendCustodyEvent(
            evidenceId = record.evidenceId,
            action = CustodyActionType.EVIDENCE_ADDED,
            actor = LOCAL_ACTOR,
            details = "Original bytes preserved locally from ${record.source}. SHA-256 recorded."
        )
        record.incidentId?.let { incidentId ->
            appendCustodyEvent(
                evidenceId = record.evidenceId,
                action = CustodyActionType.INCIDENT_ASSOCIATION_CHANGED,
                actor = LOCAL_ACTOR,
                details = "Evidence associated with incident $incidentId when added."
            )
        }
        return record
    }

    override fun updateEvidenceDetails(evidenceId: String, title: String, description: String) {
        val existing = evidenceDao.getById(evidenceId)?.toModel() ?: return
        val normalizedTitle = title.trim()
        val normalizedDescription = description.trim()
        if (existing.title == normalizedTitle && existing.description == normalizedDescription) return
        evidenceDao.updateDetails(evidenceId, normalizedTitle, normalizedDescription)
        appendCustodyEvent(
            evidenceId = evidenceId,
            action = CustodyActionType.EVIDENCE_UPDATED,
            actor = LOCAL_ACTOR,
            details = "Evidence name or description updated."
        )
    }

    override fun verifyStoredEvidenceLocally(evidenceId: String): VerificationResult {
        val record = evidenceDao.getById(evidenceId)?.toModel()
            ?: return VerificationResult(
                evidenceId = evidenceId,
                originalHash = "",
                calculatedHash = null,
                status = VerificationStatus.UNAVAILABLE,
                checkedAtMillis = System.currentTimeMillis(),
                sourceLabel = "Local Vault Copy",
                isLocalVerification = true
            )

        val checkedAt = System.currentTimeMillis()
        val storedFile = File(record.storedFilePath)
        val calculatedHash = EvidenceHashUtils.computeSha256(storedFile)

        val status = when {
            calculatedHash == null -> VerificationStatus.UNAVAILABLE
            EvidenceHashUtils.hashesMatch(record.sha256Hash, calculatedHash) -> VerificationStatus.MATCH
            else -> VerificationStatus.MISMATCH
        }

        evidenceDao.updateVerification(
            evidenceId = record.evidenceId,
            status = status.name,
            checkedAtMillis = checkedAt,
            calculatedHash = calculatedHash
        )

        val outcomeDetail = when (status) {
            VerificationStatus.MATCH ->
                "Local byte-level check: MATCH against recorded SHA-256."
            VerificationStatus.MISMATCH ->
                "Local byte-level check: MISMATCH detected against recorded SHA-256."
            else ->
                "Local byte-level check: UNAVAILABLE (stored file could not be read)."
        }
        appendCustodyEvent(
            evidenceId = record.evidenceId,
            action = CustodyActionType.INTEGRITY_VERIFIED,
            actor = LOCAL_VERIFIER_SERVICE,
            details = outcomeDetail
        )

        return VerificationResult(
            evidenceId = record.evidenceId,
            originalHash = record.sha256Hash,
            calculatedHash = calculatedHash,
            status = status,
            checkedAtMillis = checkedAt,
            sourceLabel = "Local Vault Copy",
            isLocalVerification = true
        )
    }

    override fun verifyExternalUriAgainstEvidence(
        evidenceId: String,
        uri: Uri
    ): VerificationResult {
        val record = evidenceDao.getById(evidenceId)?.toModel()
            ?: return VerificationResult(
                evidenceId = evidenceId,
                originalHash = "",
                calculatedHash = null,
                status = VerificationStatus.UNAVAILABLE,
                checkedAtMillis = System.currentTimeMillis(),
                sourceLabel = "Selected External File",
                isLocalVerification = true
            )

        val checkedAt = System.currentTimeMillis()
        val calculatedHash = EvidenceHashUtils.computeSha256(appContext, uri)
        val status = when {
            calculatedHash == null -> VerificationStatus.UNAVAILABLE
            EvidenceHashUtils.hashesMatch(record.sha256Hash, calculatedHash) -> VerificationStatus.MATCH
            else -> VerificationStatus.MISMATCH
        }

        val outcomeDetail = when (status) {
            VerificationStatus.MATCH ->
                "External file comparison (local SHA-256): MATCH."
            VerificationStatus.MISMATCH ->
                "External file comparison (local SHA-256): MISMATCH."
            else ->
                "External file comparison (local SHA-256): UNAVAILABLE (file unreadable)."
        }
        appendCustodyEvent(
            evidenceId = record.evidenceId,
            action = CustodyActionType.INTEGRITY_VERIFIED,
            actor = LOCAL_VERIFIER_SERVICE,
            details = outcomeDetail
        )

        return VerificationResult(
            evidenceId = record.evidenceId,
            originalHash = record.sha256Hash,
            calculatedHash = calculatedHash,
            status = status,
            checkedAtMillis = checkedAt,
            sourceLabel = "Selected External File",
            isLocalVerification = true
        )
    }

    override fun getAllIncidentsWithCounts(): List<IncidentWithCount> {
        return incidentDao.getAllNewestFirst().map { entity ->
            val model = entity.toModel()
            IncidentWithCount(
                incident = model,
                evidenceCount = evidenceDao.countByIncident(model.incidentId)
            )
        }
    }

    override fun getAllIncidents(): List<IncidentRecord> {
        return incidentDao.getAllNewestFirst().map { it.toModel() }
    }

    override fun getIncidentById(incidentId: String): IncidentRecord? {
        return incidentDao.getById(incidentId)?.toModel()
    }

    override fun createIncident(
        incidentId: String,
        title: String,
        description: String,
        incidentDateMillis: Long
    ): IncidentRecord {
        val record = IncidentRecord(
            incidentId = incidentId.trim(),
            title = title.trim(),
            description = description.trim(),
            incidentDateMillis = incidentDateMillis,
            createdAtMillis = System.currentTimeMillis()
        )
        incidentDao.insert(IncidentEntity.fromModel(record))
        return record
    }

    override fun setEvidenceIncident(evidenceId: String, incidentId: String?) {
        val existing = evidenceDao.getById(evidenceId)?.toModel() ?: return
        val normalizedIncidentId = incidentId?.takeIf { it.isNotBlank() }
        if (existing.incidentId == normalizedIncidentId) return
        if (normalizedIncidentId != null && incidentDao.getById(normalizedIncidentId) == null) return
        evidenceDao.updateIncidentAssociation(
            evidenceId = evidenceId,
            incidentId = normalizedIncidentId
        )
        val detail = if (normalizedIncidentId == null) {
            "Evidence removed from incident ${existing.incidentId}."
        } else {
            "Evidence associated with incident $normalizedIncidentId."
        }
        appendCustodyEvent(
            evidenceId = evidenceId,
            action = CustodyActionType.INCIDENT_ASSOCIATION_CHANGED,
            actor = LOCAL_ACTOR,
            details = detail
        )
    }

    override fun getAllCustodyEvents(): List<CustodyEvent> {
        return custodyDao.getAllNewestFirst().map { it.toModel() }
    }

    override fun getCustodyEventsForEvidence(evidenceId: String): List<CustodyEvent> {
        return custodyDao.getByEvidenceId(evidenceId).map { it.toModel() }
    }

    override fun recordEvidenceViewed(evidenceId: String) {
        val exists = evidenceDao.getById(evidenceId) != null
        if (!exists) return
        appendCustodyEvent(
            evidenceId = evidenceId,
            action = CustodyActionType.EVIDENCE_VIEWED,
            actor = LOCAL_ACTOR,
            details = "Evidence metadata and details opened on device."
        )
    }

    override fun recordEvidenceExported(
        evidenceIds: List<String>,
        formatLabel: String,
        detail: String
    ) {
        if (evidenceIds.isEmpty()) return
        evidenceIds.forEach { evidenceId ->
            appendCustodyEvent(
                evidenceId = evidenceId,
                action = CustodyActionType.EVIDENCE_EXPORTED,
                actor = LOCAL_ACTOR,
                details = "Local unsigned $formatLabel export completed. $detail"
            )
        }
    }

    override fun deleteEvidence(evidenceId: String, reason: String): Boolean {
        val existing = evidenceDao.getById(evidenceId)?.toModel() ?: return false
        val file = File(existing.storedFilePath)
        if (file.exists()) {
            file.delete()
        }
        val deleted = evidenceDao.deleteById(evidenceId) > 0
        if (deleted) {
            appendCustodyEvent(
                evidenceId = evidenceId,
                action = CustodyActionType.EVIDENCE_DELETED,
                actor = LOCAL_ACTOR,
                details = reason.ifBlank { "Authorized local removal of evidence record." }
            )
        }
        return deleted
    }

    private fun appendCustodyEvent(
        evidenceId: String,
        action: CustodyActionType,
        actor: String,
        details: String
    ) {
        val latest = custodyDao.getLatest()
        val previousRecordHash = latest?.let { prior ->
            EvidenceHashUtils.computeStringSha256(
                "${prior.eventId}|${prior.evidenceId}|${prior.action}|${prior.timestampMillis}|${prior.previousRecordHash.orEmpty()}"
            )
        }
        val event = CustodyEvent(
            eventId = EvidenceHashUtils.generateEventId(),
            evidenceId = evidenceId,
            action = action,
            actor = actor,
            timestampMillis = System.currentTimeMillis(),
            details = details,
            previousRecordHash = previousRecordHash,
            isSampleData = false
        )
        custodyDao.insert(CustodyEventEntity.fromModel(event))
    }

    companion object {
        private const val LOCAL_ACTOR = "Device User (Local)"
        private const val LOCAL_VERIFIER_SERVICE = "Local SHA-256 Verifier"
    }
}
