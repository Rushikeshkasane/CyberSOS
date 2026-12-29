package com.example.cybersos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrHistoryRepositoryTest {

    @Test
    fun persistedEntityRestoresFullAnalysisAndUsesScanEventId() {
        val analysis = QrContentAnalyzer.analyze(
            "upi://pay?pa=merchant@upi&pn=Merchant&am=25.00&cu=INR&tn=Order"
        )

        val entity = QrHistoryEntity.fromAnalysis("scan-event-1", analysis, 1234L)
        val entry = entity.toHistoryEntry()

        assertEquals("scan-event-1", entity.id)
        assertEquals(analysis.originalPayload, entity.payload)
        assertEquals(analysis.payloadType.name, entity.payloadType)
        assertEquals(analysis.riskAssessment.score, entity.riskScore)
        assertEquals(analysis.riskAssessment.level.name, entity.riskLevel)
        assertEquals(analysis.suspiciousIndicators, entity.indicatorsJson.decodeStringList())
        assertEquals(
            analysis.riskAssessment.recommendations,
            entity.recommendationsJson.decodeStringList()
        )
        assertEquals(analysis, entry.analysis)
        assertEquals(1234L, entry.scannedAtMillis)
    }

    @Test
    fun searchMatchesPayloadDomainTypeAndRiskFilter() {
        val entries = listOf(
            historyEntry("1", "https://example.com/qr", 100L),
            historyEntry("2", "http://192.0.2.10/verify-account", 200L),
            historyEntry(
                "3",
                "upi://pay?pa=merchant@upi&pn=Store&am=25.00&cu=INR",
                300L
            )
        )

        val byDomain = filterQrHistory(entries, "example.com", QrHistoryFilter.ALL)
        val byRisk = filterQrHistory(entries, "", QrHistoryFilter.HIGH)
        val byType = filterQrHistory(entries, "UPI", QrHistoryFilter.ALL)

        assertEquals(listOf("1"), byDomain.map(QrHistoryEntry::id))
        assertTrue(byRisk.all { it.analysis.riskAssessment.level == QrRiskLevel.HIGH })
        assertEquals(listOf("3"), byType.map(QrHistoryEntry::id))
    }

    private fun historyEntry(id: String, payload: String, scannedAtMillis: Long) =
        QrHistoryEntry(
            id = id,
            analysis = QrContentAnalyzer.analyze(payload),
            scannedAtMillis = scannedAtMillis
        )

    private fun String.decodeStringList(): List<String> {
        val array = org.json.JSONArray(this)
        return List(array.length()) { index -> array.getString(index) }
    }
}
