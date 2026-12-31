package com.example.cybersos.security.manual

import com.example.cybersos.security.engine.SecurityEngine
import com.example.cybersos.security.engine.ThreatInput
import com.example.cybersos.security.engine.ThreatResult
import com.example.cybersos.security.engine.ThreatSourceType

class ManualDetectionManager(
    private val securityEngine: SecurityEngine = SecurityEngine.shared
) {
    fun analyzeMessage(
        content: String,
        timestampMillis: Long? = null,
        metadata: Map<String, String> = emptyMap()
    ): ThreatResult = submit(
        content,
        ThreatSourceType.MESSAGE,
        timestampMillis,
        metadata
    )

    fun analyzeUrl(
        content: String,
        timestampMillis: Long? = null,
        metadata: Map<String, String> = emptyMap()
    ): ThreatResult = submit(
        content,
        ThreatSourceType.URL,
        timestampMillis,
        metadata
    )

    fun analyzeQrContent(
        content: String,
        timestampMillis: Long? = null,
        metadata: Map<String, String> = emptyMap()
    ): ThreatResult = submit(
        content,
        ThreatSourceType.QR,
        timestampMillis,
        metadata
    )

    fun analyzeScreenshotText(
        extractedText: String,
        timestampMillis: Long? = null,
        metadata: Map<String, String> = emptyMap()
    ): ThreatResult = submit(
        extractedText,
        ThreatSourceType.SCREENSHOT,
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
