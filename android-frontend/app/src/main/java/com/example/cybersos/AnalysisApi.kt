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

    @Throws(IOException::class)
    fun get(path: String): ApiHttpResponse = post(path, "")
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

internal data class UrlAnalysisResult(
    val url: String,
    val predictedClass: String,
    val modelScore: Double,
    val warning: String,
    val disclaimer: String
)
internal class AnalysisApi(
    private val baseUrl: String,
    private val transport: AnalysisTransport = UrlConnectionAnalysisTransport(baseUrl)
) {
    fun checkHealth() {
        val response = transport.get("/api/health")
        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "Health check returned HTTP ${response.statusCode}."
            )
        }
        val json = try {
            JSONObject(response.body)
        } catch (error: JSONException) {
            throw InvalidAnalysisResponseException(
                "Health check response was not a JSON object.",
                error
            )
        }
        if (json.optString("status") !in setOf("healthy", "ok")) {
            throw InvalidAnalysisResponseException(
                "Health check response did not report a healthy backend."
            )
        }
    }

    fun analyze(message: String): AnalysisResult {
        val normalizedMessage = message.trim()
        require(normalizedMessage.isNotEmpty()) { "Message cannot be empty." }
        require(normalizedMessage.length <= MAX_MESSAGE_LENGTH) {
            "Message cannot be longer than $MAX_MESSAGE_LENGTH characters."
        }

        val requestBody = JSONObject().put("message", normalizedMessage).toString()
        val response = transport.post("/api/analyze-sms/", requestBody)
        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The analyzer returned HTTP ${response.statusCode}."
            )
        }
        return AnalysisResponseParser.parse(response.body, normalizedMessage)
    }
    fun analyzeUrl(url: String): UrlAnalysisResult {
    val normalizedUrl = url.trim()
    require(normalizedUrl.isNotEmpty()) { "URL cannot be empty." }
    require(normalizedUrl.length <= 2048) {
        "URL cannot be longer than 2048 characters."
    }

    val uri = try {
        java.net.URI(normalizedUrl)
    } catch (e: java.net.URISyntaxException) {
        throw IllegalArgumentException("Enter a valid HTTP or HTTPS URL.", e)
    }

    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    require(scheme == "http" || scheme == "https") {
        "Only HTTP and HTTPS URLs are supported."
    }
    require(uri.isAbsolute && !uri.isOpaque && !uri.host.isNullOrBlank()) {
        "Enter a valid absolute HTTP or HTTPS URL."
    }
    require(uri.port == -1 || uri.port in 1..65535) {
        "URL contains an invalid port."
    }

    val requestBody = JSONObject()
        .put("url", normalizedUrl)
        .toString()

    val response = transport.post("/api/analyze-url/", requestBody)

    if (response.statusCode !in 200..299) {
        throw BackendApiException(
            response.statusCode,
            AnalysisResponseParser.errorMessage(response.body)
                ?: "URL analyzer returned HTTP ${response.statusCode}."
        )
    }

    val json = try {
        JSONObject(response.body)
    } catch (e: JSONException) {
        throw InvalidAnalysisResponseException(
            "URL analysis response was not a JSON object.",
            e
        )
    }

    if (json.opt("success") != true) {
        throw InvalidAnalysisResponseException(
            "URL analysis was not successful."
        )
    }

    val returnedUrl = requiredUrlString(json, "url")
    if (returnedUrl != normalizedUrl) {
        throw InvalidAnalysisResponseException(
            "URL analysis response did not match the submitted URL."
        )
    }

    val predictedClass = requiredUrlString(json, "predicted_class")
        .lowercase(Locale.ROOT)

    if (predictedClass !in setOf("phishing", "legitimate")) {
        throw InvalidAnalysisResponseException(
            "Unknown URL classification."
        )
    }

    val scoreValue = json.opt("model_score")
    val modelScore = (scoreValue as? Number)?.toDouble()

    if (modelScore == null || !modelScore.isFinite() ||
        modelScore !in 0.0..1.0
    ) {
        throw InvalidAnalysisResponseException(
            "Model score must be between 0 and 1."
        )
    }

    return UrlAnalysisResult(
        url = returnedUrl,
        predictedClass = predictedClass,
        modelScore = modelScore,
        warning = requiredUrlString(json, "warning"),
        disclaimer = requiredUrlString(json, "disclaimer")
    )
}

    private fun requiredUrlString(json: JSONObject, field: String): String {
        val value = json.opt(field)
        return (value as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidAnalysisResponseException(
                "Required URL response field '$field' is missing."
            )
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
    override fun post(path: String, body: String): ApiHttpResponse =
        request("POST", path, body)

    override fun get(path: String): ApiHttpResponse =
        request("GET", path, null)

    private fun request(method: String, path: String, body: String?): ApiHttpResponse {
        val connection = URL("${baseUrl.trimEnd('/')}/${
            path.trimStart('/')
        }").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.connectTimeout = BackendApi.CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = BackendApi.READ_TIMEOUT_MILLIS
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { output ->
                    output.write(body.toByteArray(Charsets.UTF_8))
                }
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
                ?: optionalString(json, "user_message")
                ?: "The analyzer completed without returning a summary.",
            reasons = reasons,
            recommendedAction = optionalString(json, "recommended_action")
                ?: optionalString(json, "recommendation")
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

internal fun networkFailureMessage(
    endpoint: String,
    error: Exception
): String {
    return when (error) {
        is java.net.SocketTimeoutException ->
            "Connection timed out while contacting the backend at $endpoint. Check that Flask is running and reachable."

        is java.net.ConnectException, is java.net.NoRouteToHostException ->
            "Backend is unreachable at $endpoint. Check that Flask listens on 0.0.0.0 and that Wi-Fi and the firewall allow port 5000."

        is java.net.UnknownHostException ->
            "The backend host in $endpoint could not be resolved. Check CYBERSOS_API_BASE_URL."

        is BackendApiException ->
            "Backend returned HTTP ${error.responseCode} at $endpoint: ${error.message}"

        is InvalidAnalysisResponseException ->
            "Invalid response from the backend at $endpoint: ${error.message}"

        is IOException ->
            "Network error contacting the backend at $endpoint: ${
                error.message ?: "Unknown network failure."
            }"

        else ->
            "Unexpected failure contacting $endpoint: ${
                error.message ?: "Unknown failure."
            }"
    }
}

