package com.example.cybersos.security.automatic

import com.example.cybersos.security.engine.SecurityEngine
import com.example.cybersos.security.engine.ThreatInput
import com.example.cybersos.security.engine.ThreatResult
import com.example.cybersos.security.engine.ThreatSourceType

class AutomaticDetectionManager(
    private val securityEngine: SecurityEngine = SecurityEngine.shared
) {
    fun analyzeNotificationContent(
        content: String,
        timestampMillis: Long? = null,
        metadata: Map<String, String> = emptyMap()
    ): ThreatResult = submit(
        content,
        ThreatSourceType.NOTIFICATION,
        timestampMillis,
        metadata
    )

    fun analyzeExtractedUrl(
        url: String,
        timestampMillis: Long? = null,
        metadata: Map<String, String> = emptyMap()
    ): ThreatResult = submit(
        url,
        ThreatSourceType.URL,
        timestampMillis,
        metadata
    )

    fun analyzeCallInformation(
        content: String,
        timestampMillis: Long? = null,
        metadata: Map<String, String> = emptyMap()
    ): ThreatResult = submit(
        content,
        ThreatSourceType.CALL,
        timestampMillis,
        metadata
    )

    private fun submit(
        content: String,
        sourceType: ThreatSourceType,
        timestampMillis: Long?,
        metadata: Map<String, String>
    ): ThreatResult = securityEngine.analyze(
        ThreatInput(
            content = content,
            sourceType = sourceType,
            timestampMillis = timestampMillis,
            metadata = metadata
        )
    )
}
