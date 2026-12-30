package com.example.cybersos.urlscanner.model

import android.os.Bundle

enum class UrlRiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    UNKNOWN
}

data class UrlRiskReason(
    val description: String,
    val points: Int
)

data class UrlRiskAssessment(
    val score: Int,
    val level: UrlRiskLevel,
    val reasons: List<UrlRiskReason>,
    val recommendations: List<String>,
    val isLimited: Boolean
)

data class UrlAnalysisResult(
    val originalUrl: String,
    val normalizedUrl: String,
    val domain: String,
    val hostname: String,
    val scheme: String?,
    val usesIpAddress: Boolean,
    val isKnownShortener: Boolean,
    val isPhishingPattern: Boolean,
    val isFakeGovernmentOrBank: Boolean,
    val indicators: List<String>,
    val riskAssessment: UrlRiskAssessment
)

data class UrlHistoryEntry(
    val id: String,
    val analysis: UrlAnalysisResult,
    val scannedAtMillis: Long
)

enum class UrlHistoryFilter {
    ALL,
    LOW,
    MEDIUM,
    HIGH,
    UNKNOWN
}

fun UrlAnalysisResult.toBundle(): Bundle = Bundle().apply {
    putString("original_url", originalUrl)
    putString("normalized_url", normalizedUrl)
    putString("domain", domain)
    putString("hostname", hostname)
    putString("scheme", scheme)
    putBoolean("uses_ip_address", usesIpAddress)
    putBoolean("is_known_shortener", isKnownShortener)
    putBoolean("is_phishing_pattern", isPhishingPattern)
    putBoolean("is_fake_gov_or_bank", isFakeGovernmentOrBank)
    putStringArrayList("indicators", ArrayList(indicators))
    putInt("risk_score", riskAssessment.score)
    putString("risk_level", riskAssessment.level.name)
    putBoolean("risk_limited", riskAssessment.isLimited)
    putStringArrayList("recommendations", ArrayList(riskAssessment.recommendations))
    putParcelableArrayList(
        "reasons",
        ArrayList(riskAssessment.reasons.map { reason ->
            Bundle().apply {
                putString("description", reason.description)
                putInt("points", reason.points)
            }
        })
    )
}

@Suppress("DEPRECATION")
fun Bundle.toUrlAnalysisResult(): UrlAnalysisResult {
    val reasons = getParcelableArrayList<Bundle>("reasons")
        .orEmpty()
        .map { reason ->
            UrlRiskReason(
                description = reason.getString("description").orEmpty(),
                points = reason.getInt("points")
            )
        }

    val levelStr = getString("risk_level") ?: UrlRiskLevel.UNKNOWN.name
    val riskLevel = try {
        UrlRiskLevel.valueOf(levelStr)
    } catch (_: IllegalArgumentException) {
        UrlRiskLevel.UNKNOWN
    }

    return UrlAnalysisResult(
        originalUrl = getString("original_url").orEmpty(),
        normalizedUrl = getString("normalized_url").orEmpty(),
        domain = getString("domain").orEmpty(),
        hostname = getString("hostname").orEmpty(),
        scheme = getString("scheme"),
        usesIpAddress = getBoolean("uses_ip_address"),
        isKnownShortener = getBoolean("is_known_shortener"),
        isPhishingPattern = getBoolean("is_phishing_pattern"),
        isFakeGovernmentOrBank = getBoolean("is_fake_gov_or_bank"),
        indicators = getStringArrayList("indicators").orEmpty(),
        riskAssessment = UrlRiskAssessment(
            score = getInt("risk_score"),
            level = riskLevel,
            reasons = reasons,
            recommendations = getStringArrayList("recommendations").orEmpty(),
            isLimited = getBoolean("risk_limited")
        )
    )
}
