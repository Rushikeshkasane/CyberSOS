package com.example.cybersos.evidencevault.model

import java.util.Locale

enum class VerificationStatus {
    NOT_VERIFIED,
    MATCH,
    MISMATCH,
    UNAVAILABLE;

    companion object {
        fun fromNameOrDefault(value: String?): VerificationStatus {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: NOT_VERIFIED
        }
    }
}

enum class CustodyActionType {
    EVIDENCE_ADDED,
    EVIDENCE_UPDATED,
    EVIDENCE_VIEWED,
    INTEGRITY_VERIFIED,
    EVIDENCE_EXPORTED,
    EVIDENCE_DELETED,
    INCIDENT_ASSOCIATION_CHANGED;

    companion object {
        fun fromNameOrDefault(value: String?): CustodyActionType {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: EVIDENCE_VIEWED
        }
    }
}

enum class EvidenceFileType {
    IMAGE,
    PDF,
    DOC,
    TEXT,
    OTHER;

    companion object {
        fun fromMimeOrExtension(mimeType: String?, fileName: String?): EvidenceFileType {
            val normalizedMime = mimeType.orEmpty().lowercase(Locale.US)
            val ext = fileName.orEmpty()
                .substringAfterLast('.', "")
                .lowercase(Locale.US)

            return when {
                normalizedMime.startsWith("image/") || ext in setOf("png", "jpg", "jpeg") -> IMAGE
                normalizedMime == "application/pdf" || ext == "pdf" -> PDF
                normalizedMime in setOf(
                    "application/msword",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                ) || ext in setOf("doc", "docx") -> DOC
                normalizedMime.startsWith("text/") || ext == "txt" -> TEXT
                else -> OTHER
            }
        }

        fun fromNameOrDefault(value: String?): EvidenceFileType {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: OTHER
        }
    }
}

data class EvidenceRecord(
    val evidenceId: String,
    val title: String = "",
    val incidentId: String?,
    val originalFileName: String,
    val mimeType: String,
    val fileType: EvidenceFileType,
    val fileSizeBytes: Long,
    val collectedAtMillis: Long,
    val sha256Hash: String,
    val source: String,
    val description: String,
    val storedFilePath: String,
    val sourceUri: String?,
    val verificationStatus: VerificationStatus = VerificationStatus.NOT_VERIFIED,
    val lastVerifiedAtMillis: Long? = null,
    val lastCalculatedHash: String? = null,
    val isLocalOnly: Boolean = true
) {
    val displayTitle: String
        get() = title.ifBlank { originalFileName }
}

data class IncidentRecord(
    val incidentId: String,
    val title: String,
    val description: String,
    val incidentDateMillis: Long,
    val createdAtMillis: Long
)

data class IncidentWithCount(
    val incident: IncidentRecord,
    val evidenceCount: Int
)

data class CustodyEvent(
    val eventId: String,
    val evidenceId: String,
    val action: CustodyActionType,
    val actor: String,
    val timestampMillis: Long,
    val details: String,
    val previousRecordHash: String?,
    val isSampleData: Boolean = false
)

data class VerificationResult(
    val evidenceId: String,
    val originalHash: String,
    val calculatedHash: String?,
    val status: VerificationStatus,
    val checkedAtMillis: Long,
    val sourceLabel: String,
    val isLocalVerification: Boolean = true
)

data class VaultSummary(
    val totalEvidence: Int,
    val totalIncidents: Int,
    val matchCount: Int,
    val mismatchCount: Int,
    val unavailableCount: Int,
    val notVerifiedCount: Int,
    val recentEvidence: List<EvidenceRecord>
)

data class ExportPackageItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val availableLocally: Boolean,
    val statusText: String
)

data class SelectedFileInfo(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val fileType: EvidenceFileType,
    val sizeBytes: Long,
    val extension: String
)

enum class DateFilterOption {
    ALL_DATES,
    TODAY,
    LAST_7_DAYS,
    LAST_30_DAYS,
    SPECIFIC_DATE
}

enum class ExportFormat(val extension: String, val mimeType: String) {
    JSON("json", "application/json"),
    ZIP("zip", "application/zip"),
    PDF("pdf", "application/pdf")
}

data class ExportOutcome(
    val success: Boolean,
    val exportedCount: Int,
    val format: ExportFormat,
    val message: String
)
