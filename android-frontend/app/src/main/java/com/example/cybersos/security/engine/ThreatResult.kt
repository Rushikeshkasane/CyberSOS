package com.example.cybersos.security.engine

enum class ThreatLevel {
    SAFE,
    SUSPICIOUS,
    MALICIOUS,
    UNKNOWN
}

enum class AnalysisStatus {
    ANALYZED,
    PARTIAL,
    UNAVAILABLE,
    ERROR
}

data class ThreatResult(
    val threatLevel: ThreatLevel,
    val reasons: List<String>,
    val recommendedAction: String,
    val sourceType: ThreatSourceType,
    val analysisStatus: AnalysisStatus
)
