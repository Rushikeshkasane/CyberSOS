package com.example.cybersos.evidencevault

import com.example.cybersos.evidencevault.model.EvidenceFileType
import com.example.cybersos.evidencevault.model.VerificationStatus
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class EvidenceVaultUtilsTest {

    @Test
    fun computeSha256_knownInput_matchesStandardDigest() {
        val input = ByteArrayInputStream("abc".toByteArray(Charsets.UTF_8))
        val digest = EvidenceHashUtils.computeSha256(input)
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            digest
        )
    }

    @Test
    fun computeSha256_differentBytes_produceDifferentDigests() {
        val hashA = EvidenceHashUtils.computeSha256(ByteArrayInputStream("original".toByteArray()))
        val hashB = EvidenceHashUtils.computeSha256(ByteArrayInputStream("modified".toByteArray()))
        assertNotEquals(hashA, hashB)
    }

    @Test
    fun hashesMatch_requiresAReadableCalculatedHashAndComparesWithoutCaseSensitivity() {
        assertTrue(EvidenceHashUtils.hashesMatch("abc123", "ABC123"))
        assertEquals(false, EvidenceHashUtils.hashesMatch("abc123", "changed"))
        assertEquals(false, EvidenceHashUtils.hashesMatch("abc123", null))
    }

    @Test
    fun fileTypeDetection_handlesSupportedTypes() {
        assertEquals(EvidenceFileType.IMAGE, EvidenceFileType.fromMimeOrExtension("image/png", "shot.png"))
        assertEquals(EvidenceFileType.IMAGE, EvidenceFileType.fromMimeOrExtension(null, "photo.JPEG"))
        assertEquals(EvidenceFileType.PDF, EvidenceFileType.fromMimeOrExtension("application/pdf", "report.pdf"))
        assertEquals(EvidenceFileType.DOC, EvidenceFileType.fromMimeOrExtension(null, "statement.docx"))
        assertEquals(EvidenceFileType.DOC, EvidenceFileType.fromMimeOrExtension("application/msword", "old.doc"))
        assertEquals(EvidenceFileType.TEXT, EvidenceFileType.fromMimeOrExtension("text/plain", "notes.txt"))
        assertEquals(EvidenceFileType.OTHER, EvidenceFileType.fromMimeOrExtension("application/octet-stream", "data.bin"))
    }

    @Test
    fun formatFileSize_formatsHumanReadableUnits() {
        assertEquals("512 B", EvidenceHashUtils.formatFileSize(512L))
        assertEquals("1.0 KB", EvidenceHashUtils.formatFileSize(1024L))
        assertEquals("2.50 MB", EvidenceHashUtils.formatFileSize((2.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun generateIds_followExpectedPrefixes() {
        val evidenceId = EvidenceHashUtils.generateEvidenceId()
        val incidentId = EvidenceHashUtils.generateIncidentId()
        val eventId = EvidenceHashUtils.generateEventId()
        assertTrue(evidenceId.startsWith("EVD-"))
        assertTrue(incidentId.startsWith("INC-"))
        assertTrue(eventId.startsWith("EVT-"))
    }

    @Test
    fun generateEvidenceId_createsDistinctIds() {
        assertNotEquals(
            EvidenceHashUtils.generateEvidenceId(),
            EvidenceHashUtils.generateEvidenceId()
        )
    }

    @Test
    fun verificationStatus_fallbackHandlesUnknownValue() {
        assertEquals(VerificationStatus.MATCH, VerificationStatus.fromNameOrDefault("match"))
        assertEquals(VerificationStatus.NOT_VERIFIED, VerificationStatus.fromNameOrDefault("unknown_value"))
    }
}
