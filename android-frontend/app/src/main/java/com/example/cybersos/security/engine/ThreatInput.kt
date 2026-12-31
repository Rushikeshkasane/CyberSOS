package com.example.cybersos.security.engine

enum class ThreatSourceType {
    MESSAGE,
    URL,
    QR,
    NOTIFICATION,
    SCREENSHOT,
    CALL
}

data class ThreatInput(
    val content: String,
    val sourceType: ThreatSourceType,
    val timestampMillis: Long? = null,
    val metadata: Map<String, String> = emptyMap()
) {
    override fun toString(): String =
        "ThreatInput(content=<redacted>, sourceType=$sourceType, " +
            "timestampMillis=$timestampMillis, metadata=<redacted>)"
}
