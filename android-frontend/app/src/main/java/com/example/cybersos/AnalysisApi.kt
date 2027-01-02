package com.example.cybersos

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import android.util.Log

internal data class AnalysisResult(
    val riskLevel: String,
    val assessment: String,
    val reasons: List<String>,
    val recommendedAction: String,
    val receivedText: String,
    val analysisStatus: String?,
    val analysisSource: String?,
    val prediction: String? = null,
    val classificationType: String? = null,
    val modelName: String? = null,
    val modelScores: Map<String, Double>? = null,
    val secondaryPrediction: String? = null,
    val secondarySpamScore: Double? = null,
    val secondaryStatus: String? = null,
    val requestId: String? = null,
    val responseRequestId: String? = null,
    val httpStatusCode: Int? = null
)

internal data class ApiHttpResponse(
    val statusCode: Int,
    val body: String,
    val requestId: String? = null
)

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

internal data class UrlAnalysisApiResponse(
    val submittedUrl: String,
    val predictedClass: String,
    val modelScore: Double,
    val warning: String,
    val disclaimer: String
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
    fun analyzeHybrid(message: String): AnalysisResult {
        val normalizedMessage = message.trim()

        require(normalizedMessage.isNotEmpty()) {
            "Message cannot be empty."
        }
        require(normalizedMessage.length <= MAX_MESSAGE_LENGTH) {
            "Message cannot be longer than $MAX_MESSAGE_LENGTH characters."
        }

        val requestBody = JSONObject()
            .put("message", normalizedMessage)
            .toString()

        val response = transport.post("/api/analyze-hybrid", requestBody)

        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The hybrid analyzer returned HTTP ${response.statusCode}."
            )
        }

        val parsed = AnalysisResponseParser.parse(response.body, normalizedMessage)
        return parsed.copy(httpStatusCode = response.statusCode)
    }

    fun analyzeMarathi(message: String): AnalysisResult {
        val normalizedMessage = message.trim()
        require(normalizedMessage.isNotEmpty()) { "Message cannot be empty." }
        require(normalizedMessage.length <= MAX_MESSAGE_LENGTH) {
            "Message cannot be longer than $MAX_MESSAGE_LENGTH characters."
        }

        val requestBody = JSONObject().put("message", normalizedMessage).toString()
        val response = transport.post("/api/predict-marathi", requestBody)
        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The Marathi analyzer returned HTTP ${response.statusCode}."
            )
        }
        return AnalysisResponseParser.parseMarathi(response.body, normalizedMessage)
    }

    fun analyzeQr(payload: String, payloadType: String): QrAnalysisApiResponse {
        require(payload.isNotBlank()) { "Payload cannot be empty." }
        val normalizedPayloadType = payloadType.trim().uppercase(Locale.ROOT)
        require(normalizedPayloadType in QR_PAYLOAD_TYPES) { "Payload type is invalid." }

        val requestJson = JSONObject().apply {
            put("payload", payload)
            put("payload_type", normalizedPayloadType)
        }
        val response = transport.post("/api/qr/analyze", requestJson.toString())
        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The QR analyzer returned HTTP ${response.statusCode}."
            )
        }
        return parseQrResponse(response.body)
    }

    fun analyzeUrl(url: String): UrlAnalysisApiResponse {
        val normalizedUrl = url.trim()
        require(normalizedUrl.isNotEmpty()) { "URL cannot be empty." }
        require(normalizedUrl.length <= MAX_URL_LENGTH) {
            "URL cannot be longer than $MAX_URL_LENGTH characters."
        }

        val requestJson = JSONObject().put("url", normalizedUrl)
        val response = transport.post("/api/analyze-url/", requestJson.toString())
        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The URL analyzer returned HTTP ${response.statusCode}."
            )
        }
        return parseUrlResponse(response.body, normalizedUrl)
    }

    private fun parseUrlResponse(body: String, submittedUrl: String): UrlAnalysisApiResponse {
        val json = try {
            JSONObject(body)
        } catch (e: JSONException) {
            throw InvalidAnalysisResponseException("URL response was not valid JSON.", e)
        }
        if (json.opt("success") != true) {
            throw InvalidAnalysisResponseException("URL analysis was not successful.")
        }

        val returnedUrl = requiredString(json, "url")
        val predictedClass = requiredString(json, "predicted_class").lowercase(Locale.ROOT)
        if (predictedClass !in setOf("legitimate", "phishing")) {
            throw InvalidAnalysisResponseException("Unknown URL model prediction.")
        }
        val scoreValue = json.opt("model_score")
        val modelScore = (scoreValue as? Number)?.toDouble()
        if (modelScore == null || !modelScore.isFinite() || modelScore !in 0.0..1.0) {
            throw InvalidAnalysisResponseException("Model score must be between 0 and 1.")
        }

        return UrlAnalysisApiResponse(
            submittedUrl = if (returnedUrl.isNotBlank()) returnedUrl else submittedUrl,
            predictedClass = predictedClass,
            modelScore = modelScore,
            warning = requiredString(json, "warning"),
            disclaimer = requiredString(json, "disclaimer")
        )
    }

    private fun parseQrResponse(body: String): QrAnalysisApiResponse {
        val json = try {
            JSONObject(body)
        } catch (e: JSONException) {
            throw InvalidAnalysisResponseException("Response was not a JSON object.", e)
        }

        val successValue = json.opt("success")
        if (successValue !is Boolean || !successValue) {
            throw InvalidAnalysisResponseException("QR analysis was not successful.")
        }

        val payloadType = requiredString(json, "payload_type").uppercase(Locale.ROOT)
        if (payloadType !in QR_PAYLOAD_TYPES) {
            throw InvalidAnalysisResponseException("Unknown QR payload type.")
        }
        val riskLevel = requiredString(json, "risk_level").uppercase(Locale.ROOT)
        if (riskLevel !in QR_RISK_LEVELS) {
            throw InvalidAnalysisResponseException("Unknown risk level.")
        }
        val riskScoreValue = json.opt("risk_score")
        val riskScore = (riskScoreValue as? Number)?.toInt()
        if (riskScore == null || riskScore !in 0..100 ||
            riskScore.toDouble() != (riskScoreValue as Number).toDouble()
        ) {
            throw InvalidAnalysisResponseException("Risk score must be an integer from 0 to 100.")
        }

        val findingsValue = json.opt("findings")
        if (findingsValue !is JSONArray) {
            throw InvalidAnalysisResponseException("Findings were malformed.")
        }
        val reasons = (0 until findingsValue.length()).map { index ->
            val finding = findingsValue.opt(index)
            if (finding !is JSONObject) {
                throw InvalidAnalysisResponseException("A finding was malformed.")
            }
            requiredString(finding, "description")
        }
        val classification = requiredString(json, "explanation")
        val recommendation = requiredString(json, "recommended_action")

        return QrAnalysisApiResponse(
            success = true,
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
        const val MAX_URL_LENGTH = 2048
        val QR_PAYLOAD_TYPES = setOf("URL", "UPI", "TEXT", "OTHER")
        val QR_RISK_LEVELS = setOf("HIGH", "MEDIUM", "LOW")
    }

    private fun requiredString(json: JSONObject, field: String): String {
        val value = json.opt(field)
        return (value as? String)?.takeIf { it.isNotBlank() }?.trim()
            ?: throw InvalidAnalysisResponseException("Required field '$field' is missing.")
    }
}

internal class UrlConnectionAnalysisTransport(
    private val baseUrl: String
) : AnalysisTransport {
    override fun post(path: String, body: String): ApiHttpResponse {
        val resolvedUrl = URL("${baseUrl.trimEnd('/')}/${path.trimStart('/')}")
        Log.d(
            "CyberSOS",
            "HTTP request starting endpoint=$path host=${resolvedUrl.host} " +
                "port=${resolvedUrl.port}"
        )
        val connection = resolvedUrl.openConnection() as HttpURLConnection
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
            Log.d(
                "CyberSOS",
                "HTTP response received endpoint=$path http=$statusCode"
            )
            val responseStream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val responseBody = responseStream?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            } ?: ""
            return ApiHttpResponse(statusCode, responseBody)
        } catch (error: IOException) {
            Log.e(
                "CyberSOS",
                "HTTP request exception endpoint=$path host=${resolvedUrl.host} " +
                    "port=${resolvedUrl.port} type=${error.javaClass.simpleName} " +
                    "message=${error.message}",
                error
            )
            throw error
        } finally {
            connection.disconnect()
        }
    }
}

internal object AnalysisResponseParser {
    fun parseMarathi(body: String, submittedMessage: String): AnalysisResult {
        val json = try {
            JSONObject(body)
        } catch (e: JSONException) {
            throw InvalidAnalysisResponseException("Response was not a JSON object.", e)
        }

        if (json.opt("success") != true) {
            throw InvalidAnalysisResponseException("Marathi analysis was not successful.")
        }
        if (!requiredString(json, "language").equals("Marathi", ignoreCase = true)) {
            throw InvalidAnalysisResponseException("Response language was not Marathi.")
        }

        val prediction = requiredString(json, "prediction").uppercase(Locale.ROOT)
        if (prediction !in setOf("HAM", "SPAM")) {
            throw InvalidAnalysisResponseException("Unknown Marathi model prediction.")
        }
        val classificationType = requiredString(json, "classification_type")
        if (classificationType != "binary_spam_detection") {
            throw InvalidAnalysisResponseException("Unknown Marathi classification type.")
        }
        val modelName = requiredString(json, "model_name")
        val riskLevel = requiredString(json, "risk_level").uppercase(Locale.ROOT)
        if (riskLevel !in setOf("HIGH", "MEDIUM", "LOW")) {
            throw InvalidAnalysisResponseException("Unknown risk level.")
        }

        val reasonsValue = json.opt("reasons")
        if (reasonsValue !is JSONArray) {
            throw InvalidAnalysisResponseException("Reasons were malformed.")
        }
        val reasons = (0 until reasonsValue.length()).map { index ->
            val reason = reasonsValue.opt(index)
            if (reason !is String || reason.isBlank()) {
                throw InvalidAnalysisResponseException("A reason was malformed.")
            }
            reason.trim()
        }

        return AnalysisResult(
            riskLevel = riskLevel,
            assessment = requiredString(json, "message"),
            reasons = reasons,
            recommendedAction = requiredString(json, "recommended_action"),
            receivedText = optionalString(json, "received_text") ?: submittedMessage,
            analysisStatus = "Experimental Marathi spam/ham classification",
            analysisSource = null,
            prediction = prediction,
            classificationType = classificationType,
            modelName = modelName
        )
    }

    fun parse(body: String, submittedMessage: String): AnalysisResult {
        val json = try {
            JSONObject(body)
        } catch (e: JSONException) {
            throw InvalidAnalysisResponseException("Response was not a JSON object.", e)
        }

        val status = optionalString(json, "status")
        if (status != null && status.equals("error", ignoreCase = true)) {
            throw InvalidAnalysisResponseException(
                optionalString(json, "message")
                    ?: "The analyzer returned an error response."
            )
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
            analysisSource = optionalString(json, "analysis_source"),
            prediction = optionalString(json, "prediction"),
            classificationType = optionalString(json, "classification_type"),
            modelName = optionalString(json, "model_name"),
            secondaryPrediction = optionalString(json, "secondary_prediction"),
            secondarySpamScore = (json.opt("secondary_spam_score") as? Number)?.toDouble(),
            secondaryStatus = optionalString(json, "secondary_status")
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
