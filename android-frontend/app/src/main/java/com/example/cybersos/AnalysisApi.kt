package com.example.cybersos

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal data class AnalysisResult(
    val riskLevel: String,
    val assessment: String,
    val reasons: List<String>,
    val recommendedAction: String,
    val receivedText: String,
    val analysisStatus: String?,
    val analysisSource: String?
)

internal data class ApiHttpResponse(val statusCode: Int, val body: String)

internal fun interface AnalysisTransport {
    @Throws(IOException::class)
    fun post(path: String, body: String): ApiHttpResponse
}

internal data class QrAnalysisApiResponse(
    val success: Boolean,
    val payloadType: String,
    val riskLevel: String,
    val riskScore: Int,
    val classification: String,
    val reasons: List<String>,
    val recommendation: String
)

internal class AnalysisApi(
    private val baseUrl: String,
    private val transport: AnalysisTransport = UrlConnectionAnalysisTransport(baseUrl)
) {
    fun analyze(message: String): AnalysisResult {
        val normalizedMessage = message.trim()
        require(normalizedMessage.isNotEmpty()) { "Message cannot be empty." }
        require(normalizedMessage.length <= MAX_MESSAGE_LENGTH) {
            "Message cannot be longer than $MAX_MESSAGE_LENGTH characters."
        }

        val requestBody = JSONObject().put("message", normalizedMessage).toString()
        val response = transport.post("/analyze", requestBody)
        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The analyzer returned HTTP ${response.statusCode}."
            )
        }
        return AnalysisResponseParser.parse(response.body, normalizedMessage)
    }

    fun analyzeQr(payload: String, payloadType: String? = null): QrAnalysisApiResponse {
        val normalizedPayload = payload.trim()
        require(normalizedPayload.isNotEmpty()) { "Payload cannot be empty." }

        val requestJson = JSONObject().apply {
            put("payload", normalizedPayload)
            payloadType?.takeIf { it.isNotBlank() }?.let { put("payload_type", it) }
        }
        val response = transport.post("/api/analyzer/qr", requestJson.toString())
        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The QR analyzer returned HTTP ${response.statusCode}."
            )
        }
        return parseQrResponse(response.body)
    }

    private fun parseQrResponse(body: String): QrAnalysisApiResponse {
        val json = try {
            JSONObject(body)
        } catch (e: JSONException) {
            throw InvalidAnalysisResponseException("Response was not a JSON object.", e)
        }

        val success = json.optBoolean("success", true)
        val payloadType = json.optString("payload_type").ifBlank { "OTHER" }
        val riskLevel = json.optString("risk_level").ifBlank { "LOW" }.uppercase(Locale.ROOT)
        val riskScore = json.optInt("risk_score", 0).coerceIn(0, 100)
        val classification = json.optString("classification").ifBlank { "CLASSIFIED" }
        val recommendation = json.optString("recommendation").ifBlank {
            "Verify the destination independently before opening links or completing payments."
        }

        val reasonsJson = json.optJSONArray("reasons")
        val reasons = if (reasonsJson != null) {
            (0 until reasonsJson.length()).mapNotNull { i ->
                reasonsJson.optString(i).takeIf { it.isNotBlank() }
            }
        } else {
            emptyList()
        }

        return QrAnalysisApiResponse(
            success = success,
            payloadType = payloadType,
            riskLevel = riskLevel,
            riskScore = riskScore,
            classification = classification,
            reasons = reasons,
            recommendation = recommendation
        )
    }

    private companion object {
        const val MAX_MESSAGE_LENGTH = 5000
    }
}

internal class UrlConnectionAnalysisTransport(
    private val baseUrl: String
) : AnalysisTransport {
    override fun post(path: String, body: String): ApiHttpResponse {
        val connection = URL("${baseUrl.trimEnd('/')}/${
            path.trimStart('/')
        }").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.doOutput = true
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.outputStream.use { output ->
                output.write(body.toByteArray(Charsets.UTF_8))
            }

            val statusCode = connection.responseCode
            val responseStream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val responseBody = responseStream?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            } ?: ""
            return ApiHttpResponse(statusCode, responseBody)
        } finally {
            connection.disconnect()
        }
    }
}

internal object AnalysisResponseParser {
    fun parse(body: String, submittedMessage: String): AnalysisResult {
        val json = try {
            JSONObject(body)
        } catch (e: JSONException) {
            throw InvalidAnalysisResponseException("Response was not a JSON object.", e)
        }

        val riskLevel = requiredString(json, "risk_level").uppercase(Locale.ROOT)
        if (riskLevel !in setOf("HIGH", "MEDIUM", "LOW")) {
            throw InvalidAnalysisResponseException("Unknown risk level.")
        }

        val reasonsValue = json.opt("reasons")
        val reasons = when (reasonsValue) {
            null, JSONObject.NULL -> emptyList()
            is JSONArray -> (0 until reasonsValue.length()).map { index ->
                val reason = reasonsValue.opt(index)
                if (reason !is String || reason.isBlank()) {
                    throw InvalidAnalysisResponseException("A reason was malformed.")
                }
                reason.trim()
            }
            else -> throw InvalidAnalysisResponseException("Reasons were malformed.")
        }

        val receivedText = optionalString(json, "received_text")
            ?.ifBlank { submittedMessage }
            ?: submittedMessage
        return AnalysisResult(
            riskLevel = riskLevel,
            assessment = optionalString(json, "message")
                ?: "The analyzer completed without returning a summary.",
            reasons = reasons,
            recommendedAction = optionalString(json, "recommended_action")
                ?: "Use caution and verify unexpected requests through an official channel.",
            receivedText = receivedText,
            analysisStatus = optionalString(json, "analysis_status")
                ?: optionalString(json, "status"),
            analysisSource = optionalString(json, "analysis_source")
        )
    }

    fun errorMessage(body: String): String? {
        val json = try {
            JSONObject(body)
        } catch (_: JSONException) {
            return null
        }
        return optionalString(json, "message") ?: optionalString(json, "error")
    }

    private fun requiredString(json: JSONObject, field: String): String {
        return optionalString(json, field)
            ?: throw InvalidAnalysisResponseException("Required field '$field' is missing.")
    }

    private fun optionalString(json: JSONObject, field: String): String? {
        val value = json.opt(field)
        return (value as? String)?.takeIf { it.isNotBlank() }?.trim()
    }
}

internal class InvalidAnalysisResponseException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

internal class BackendApiException(
    val responseCode: Int,
    message: String
) : Exception(message)
