package com.example.cybersos

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal object QrHistoryAnalysisCodec {
    @Throws(JSONException::class)
    fun encode(analysis: QrContentAnalysis): String =
        JSONObject()
            .put("originalPayload", analysis.originalPayload)
            .put("payloadType", analysis.payloadType.name)
            .putNullable("extractedDomain", analysis.extractedDomain)
            .putNullable("urlScheme", analysis.urlScheme)
            .put(
                "urls",
                JSONArray().apply {
                    analysis.urls.forEach { url ->
                        put(
                            JSONObject()
                                .put("payload", url.payload)
                                .put("hostname", url.hostname)
                                .put("domain", url.domain)
                                .putNullable("scheme", url.scheme)
                                .put("usesIpAddress", url.usesIpAddress)
                                .put("knownShortener", url.isKnownShortener)
                                .put("indicators", encodeStringArray(url.indicators))
                        )
                    }
                }
            )
            .put(
                "upiDetails",
                analysis.upiDetails?.let { upi ->
                    JSONObject()
                        .putNullable("payeeAddress", upi.payeeAddress)
                        .putNullable("payeeName", upi.payeeName)
                        .putNullable("amount", upi.amount)
                        .putNullable("currency", upi.currency)
                        .putNullable("transactionNote", upi.transactionNote)
                } ?: JSONObject.NULL
            )
            .put("suspiciousIndicators", encodeStringArray(analysis.suspiciousIndicators))
            .put("processingStatus", analysis.processingStatus.name)
            .put(
                "riskAssessment",
                JSONObject()
                    .put("score", analysis.riskAssessment.score)
                    .put("level", analysis.riskAssessment.level.name)
                    .put(
                        "reasons",
                        JSONArray().apply {
                            analysis.riskAssessment.reasons.forEach { reason ->
                                put(
                                    JSONObject()
                                        .put("description", reason.description)
                                        .put("points", reason.points)
                                )
                            }
                        }
                    )
                    .put(
                        "recommendations",
                        encodeStringArray(analysis.riskAssessment.recommendations)
                    )
                    .put("isLimited", analysis.riskAssessment.isLimited)
            )
            .toString()

    @Throws(JSONException::class)
    fun decode(encoded: String): QrContentAnalysis {
        val root = JSONObject(encoded)
        val urlsJson = root.getJSONArray("urls")
        val urls = List(urlsJson.length()) { index ->
            val url = urlsJson.getJSONObject(index)
            QrUrlInfo(
                payload = url.getString("payload"),
                hostname = url.getString("hostname"),
                domain = url.getString("domain"),
                scheme = url.optStringOrNull("scheme"),
                usesIpAddress = url.getBoolean("usesIpAddress"),
                isKnownShortener = url.getBoolean("knownShortener"),
                indicators = decodeStringArray(url.getJSONArray("indicators"))
            )
        }
        val upiJson = root.optJSONObject("upiDetails")
        val riskJson = root.getJSONObject("riskAssessment")
        val reasonsJson = riskJson.getJSONArray("reasons")
        val reasons = List(reasonsJson.length()) { index ->
            val reason = reasonsJson.getJSONObject(index)
            QrRiskReason(
                description = reason.getString("description"),
                points = reason.getInt("points")
            )
        }
        return QrContentAnalysis(
            originalPayload = root.getString("originalPayload"),
            payloadType = QrContentType.valueOf(root.getString("payloadType")),
            extractedDomain = root.optStringOrNull("extractedDomain"),
            urlScheme = root.optStringOrNull("urlScheme"),
            urls = urls,
            upiDetails = upiJson?.let { upi ->
                QrUpiInfo(
                    payeeAddress = upi.optStringOrNull("payeeAddress"),
                    payeeName = upi.optStringOrNull("payeeName"),
                    amount = upi.optStringOrNull("amount"),
                    currency = upi.optStringOrNull("currency"),
                    transactionNote = upi.optStringOrNull("transactionNote")
                )
            },
            suspiciousIndicators = decodeStringArray(root.getJSONArray("suspiciousIndicators")),
            processingStatus = QrProcessingStatus.valueOf(root.getString("processingStatus")),
            riskAssessment = QrRiskAssessment(
                score = riskJson.getInt("score"),
                level = QrRiskLevel.valueOf(riskJson.getString("level")),
                reasons = reasons,
                recommendations = decodeStringArray(riskJson.getJSONArray("recommendations")),
                isLimited = riskJson.getBoolean("isLimited")
            )
        )
    }

    @Throws(JSONException::class)
    fun encodeStringList(values: List<String>): String = encodeStringArray(values).toString()

    private fun encodeStringArray(values: List<String>): JSONArray =
        JSONArray().apply { values.forEach(::put) }

    private fun decodeStringArray(values: JSONArray): List<String> =
        List(values.length()) { index -> values.getString(index) }

    private fun JSONObject.putNullable(name: String, value: String?): JSONObject =
        put(name, value ?: JSONObject.NULL)

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name).takeIf(String::isNotEmpty)
}
