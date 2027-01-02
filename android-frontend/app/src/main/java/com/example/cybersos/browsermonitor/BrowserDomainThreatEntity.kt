package com.example.cybersos.browsermonitor

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import org.json.JSONArray

/**
 * Privacy-conscious Room entity storing analyzed domain observations inside the existing
 * [com.example.cybersos.urlscanner.repository.UrlHistoryDatabase].
 *
 * Intentionally excludes raw DNS packets, full URLs, browser page content, and credentials.
 */
@Entity(
    tableName = "browser_domain_threats",
    indices = [
        Index(value = ["timestampMillis"]),
        Index(value = ["domain"]),
        Index(value = ["riskLevel"])
    ]
)
data class BrowserDomainThreatEntity(
    @PrimaryKey val id: String,
    val domain: String,
    val queryType: Int,
    val riskLevel: String,
    val evidenceStrength: String,
    val score: Int,
    val reasonsJson: String,
    val recommendedAction: String,
    val analysisSource: String,
    val timestampMillis: Long,
    val hitCount: Int = 1
) {
    fun toAnalysisResult(): DomainAnalysisResult {
        val parsedRisk = try {
            DomainRiskLevel.valueOf(riskLevel)
        } catch (_: IllegalArgumentException) {
            DomainRiskLevel.UNKNOWN
        }
        val parsedStrength = try {
            EvidenceStrength.valueOf(evidenceStrength)
        } catch (_: IllegalArgumentException) {
            EvidenceStrength.INSUFFICIENT
        }
        val parsedSource = try {
            DomainAnalysisSource.valueOf(analysisSource)
        } catch (_: IllegalArgumentException) {
            DomainAnalysisSource.LOCAL_RULE_BASED
        }
        val reasons = try {
            val array = JSONArray(reasonsJson)
            buildList {
                for (i in 0 until array.length()) {
                    add(array.getString(i))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }

        return DomainAnalysisResult(
            domain = domain,
            riskLevel = parsedRisk,
            reasons = reasons,
            recommendedAction = recommendedAction,
            timestampMillis = timestampMillis,
            analysisSource = parsedSource,
            evidenceStrength = parsedStrength,
            queryType = queryType,
            score = score
        )
    }

    companion object {
        fun fromAnalysis(
            id: String,
            result: DomainAnalysisResult,
            hitCount: Int = 1
        ): BrowserDomainThreatEntity = BrowserDomainThreatEntity(
            id = id,
            domain = result.domain,
            queryType = result.queryType,
            riskLevel = result.riskLevel.name,
            evidenceStrength = result.evidenceStrength.name,
            score = result.score,
            reasonsJson = JSONArray(result.reasons).toString(),
            recommendedAction = result.recommendedAction,
            analysisSource = result.analysisSource.name,
            timestampMillis = result.timestampMillis,
            hitCount = hitCount
        )
    }
}
