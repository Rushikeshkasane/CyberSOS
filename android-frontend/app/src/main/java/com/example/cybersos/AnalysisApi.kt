
package com.example.cybersos

import com.example.cybersos.security.engine.ThreatResult
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.util.Locale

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
    val requestId: String? = null,
    val responseRequestId: String? = null,
    val httpStatusCode: Int? = null,
    val secondaryStatus: String? = null,
    val secondaryModel: String? = null,
    val localThreatResult: ThreatResult? = null
)

internal data class ApiHttpResponse(
    val statusCode: Int,
    val body: String,
    val requestId: String? = null
)

internal fun interface AnalysisTransport {
    @Throws(IOException::class)
    fun post(path: String, body: String): ApiHttpResponse

    @Throws(IOException::class)
    fun post(path: String, body: String, requestId: String): ApiHttpResponse =
        post(path, body)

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

internal data class UrlAnalysisApiResponse(
    val submittedUrl: String,
    val predictedClass: String,
    val modelScore: Double,
    val warning: String,
    val disclaimer: String
) {
    val url: String
        get() = submittedUrl
}

internal enum class BackendFailureKind {
    NETWORK,
    HTTP,
    INVALID_RESPONSE
}

internal data class BackendFailure(
    val kind: BackendFailureKind,
    val statusCode: Int? = null
)

internal sealed class BackendAttempt<out Remote, out Fallback> {
    data class Remote<T>(
        val value: T
    ) : BackendAttempt<T, Nothing>()

    data class LocalFallback<T>(
        val value: T,
        val failure: BackendFailure
    ) : BackendAttempt<Nothing, T>()
}

internal fun <Remote, Fallback> runBackendWithLocalFallback(
    backendCall: () -> Remote,
    localFallback: (BackendFailure) -> Fallback
): BackendAttempt<Remote, Fallback> {
    return try {
        BackendAttempt.Remote(backendCall())
    } catch (_: IOException) {
        val failure = BackendFailure(BackendFailureKind.NETWORK)
        BackendAttempt.LocalFallback(localFallback(failure), failure)
    } catch (error: BackendApiException) {
        val failure = BackendFailure(
            kind = BackendFailureKind.HTTP,
            statusCode = error.responseCode
        )
        BackendAttempt.LocalFallback(localFallback(failure), failure)
    } catch (_: InvalidAnalysisResponseException) {
        val failure = BackendFailure(BackendFailureKind.INVALID_RESPONSE)
        BackendAttempt.LocalFallback(localFallback(failure), failure)
    }
}

internal class AnalysisApi(
    private val baseUrl: String,
    private val transport: AnalysisTransport =
        UrlConnectionAnalysisTransport(baseUrl)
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
        val normalizedMessage = normalizeMessage(message)

        val requestBody = JSONObject()
            .put("message", normalizedMessage)
            .toString()

        val response = transport.post(
            "/api/analyze-sms/",
            requestBody
        )

        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The analyzer returned HTTP ${response.statusCode}."
            )
        }

        return AnalysisResponseParser.parse(
            response.body,
            normalizedMessage
        )
    }

    fun analyzeMarathi(message: String): AnalysisResult {
        val normalizedMessage = normalizeMessage(message)

        val requestBody = JSONObject()
            .put("message", normalizedMessage)
            .toString()

        val response = transport.post(
            "/api/predict-marathi",
            requestBody
        )

        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The Marathi analyzer returned HTTP ${response.statusCode}."
            )
        }

        return AnalysisResponseParser.parseMarathi(
            response.body,
            normalizedMessage
        )
    }

    fun analyzeHybrid(
        message: String,
        requestId: String
    ): AnalysisResult {
        val normalizedMessage = normalizeMessage(message)

        require(requestId.isNotBlank()) {
            "Request ID cannot be empty."
        }

        val requestBody = JSONObject()
            .put("message", normalizedMessage)
            .toString()

        val response = transport.post(
            HYBRID_ANALYSIS_PATH,
            requestBody,
            requestId
        )

        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The hybrid analyzer returned HTTP ${response.statusCode}."
            )
        }

        if (
            response.requestId != null &&
            response.requestId != requestId
        ) {
            throw InvalidAnalysisResponseException(
                "The hybrid analyzer response did not match request ID $requestId."
            )
        }

        val result = AnalysisResponseParser.parse(
            response.body,
            normalizedMessage
        )

        if (result.prediction.isNullOrBlank()) {
            throw InvalidAnalysisResponseException(
                "Required field 'prediction' is missing."
            )
        }

        return result.copy(
            requestId = requestId,
            responseRequestId = response.requestId,
            httpStatusCode = response.statusCode
        )
    }

    private fun normalizeMessage(message: String): String {
        val normalizedMessage = message.trim()

        require(normalizedMessage.isNotEmpty()) {
            "Message cannot be empty."
        }

        require(normalizedMessage.length <= MAX_MESSAGE_LENGTH) {
            "Message cannot be longer than $MAX_MESSAGE_LENGTH characters."
        }

        return normalizedMessage
    }

    fun analyzeUrl(url: String): UrlAnalysisApiResponse {
        val normalizedUrl = url.trim()

        require(normalizedUrl.isNotEmpty()) {
            "URL cannot be empty."
        }

        require(normalizedUrl.length <= MAX_URL_LENGTH) {
            "URL cannot be longer than $MAX_URL_LENGTH characters."
        }

        val uri = try {
            URI(normalizedUrl)
        } catch (error: URISyntaxException) {
            throw IllegalArgumentException(
                "Enter a valid HTTP or HTTPS URL.",
                error
            )
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)

        require(scheme == "http" || scheme == "https") {
            "Only HTTP and HTTPS URLs are supported."
        }

        require(
            uri.isAbsolute &&
                !uri.isOpaque &&
                !uri.host.isNullOrBlank()
        ) {
            "Enter a valid absolute HTTP or HTTPS URL."
        }

        require(uri.port == -1 || uri.port in 1..65535) {
            "URL contains an invalid port."
        }

        val requestBody = JSONObject()
            .put("url", normalizedUrl)
            .toString()

        val response = transport.post(
            "/api/analyze-url/",
            requestBody
        )

        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The URL analyzer returned HTTP ${response.statusCode}."
            )
        }

        return parseUrlResponse(
            response.body,
            normalizedUrl
        )
    }

    fun analyzeQr(
        payload: String,
        payloadType: String
    ): QrAnalysisApiResponse {
        require(payload.isNotBlank()) {
            "Payload cannot be empty."
        }

        val normalizedPayloadType =
            payloadType.trim().uppercase(Locale.ROOT)

        require(normalizedPayloadType in QR_PAYLOAD_TYPES) {
            "Payload type is invalid."
        }

        val requestJson = JSONObject().apply {
            put("payload", payload)
            put("payload_type", normalizedPayloadType)
        }

        val response = transport.post(
            "/api/qr/analyze",
            requestJson.toString()
        )

        if (response.statusCode !in 200..299) {
            throw BackendApiException(
                response.statusCode,
                AnalysisResponseParser.errorMessage(response.body)
                    ?: "The QR analyzer returned HTTP ${response.statusCode}."
            )
        }

        return parseQrResponse(response.body)
    }

    private fun parseUrlResponse(
        body: String,
        submittedUrl: String
    ): UrlAnalysisApiResponse {
        val json = try {
            JSONObject(body)
        } catch (error: JSONException) {
            throw InvalidAnalysisResponseException(
                "Response was not a JSON object.",
                error
            )
        }

        if (json.opt("success") != true) {
            throw InvalidAnalysisResponseException(
                "URL analysis was not successful."
            )
        }

        val returnedUrl = requiredString(json, "url")

        if (returnedUrl != submittedUrl) {
            throw InvalidAnalysisResponseException(
                "URL analysis response did not match the submitted URL."
            )
        }

        val predictedClass = requiredString(
            json,
            "predicted_class"
        ).lowercase(Locale.ROOT)

        if (predictedClass !in URL_PREDICTION_CLASSES) {
            throw InvalidAnalysisResponseException(
                "Unknown URL prediction class."
            )
        }

        val scoreValue = json.opt("model_score")
        val modelScore = (scoreValue as? Number)?.toDouble()

        if (
            modelScore == null ||
            !modelScore.isFinite() ||
            modelScore !in 0.0..1.0
        ) {
            throw InvalidAnalysisResponseException(
                "URL model score must be between 0 and 1."
            )
        }

        return UrlAnalysisApiResponse(
            submittedUrl = returnedUrl,
            predictedClass = predictedClass,
            modelScore = modelScore,
            warning = requiredString(json, "warning"),
            disclaimer = requiredString(json, "disclaimer")
        )
    }

    private fun parseQrResponse(
        body: String
    ): QrAnalysisApiResponse {
        val json = try {
            JSONObject(body)
        } catch (error: JSONException) {
            throw InvalidAnalysisResponseException(
                "Response was not a JSON object.",
                error
            )
        }

        val successValue = json.opt("success")

        if (successValue !is Boolean || !successValue) {
            throw InvalidAnalysisResponseException(
                "QR analysis was not successful."
            )
        }

        val payloadType = requiredString(
            json,
            "payload_type"
        ).uppercase(Locale.ROOT)

        if (payloadType !in QR_PAYLOAD_TYPES) {
            throw InvalidAnalysisResponseException(
                "Unknown QR payload type."
            )
        }

        val riskLevel = requiredString(
            json,
            "risk_level"
        ).uppercase(Locale.ROOT)

        if (riskLevel !in QR_RISK_LEVELS) {
            throw InvalidAnalysisResponseException(
                "Unknown risk level."
            )
        }

        val riskScoreValue = json.opt("risk_score")
        val riskScore = (riskScoreValue as? Number)?.toInt()

        if (
            riskScore == null ||
            riskScore !in 0..100 ||
            riskScore.toDouble() !=
                (riskScoreValue as Number).toDouble()
        ) {
            throw InvalidAnalysisResponseException(
                "Risk score must be an integer from 0 to 100."
            )
        }

        val findingsValue = json.opt("findings")

        if (findingsValue !is JSONArray) {
            throw InvalidAnalysisResponseException(
                "Findings were malformed."
            )
        }

        val reasons = (0 until findingsValue.length()).map { index ->
            val finding = findingsValue.opt(index)

            if (finding !is JSONObject) {
                throw InvalidAnalysisResponseException(
                    "A finding was malformed."
                )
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

    companion object {
        const val HYBRID_ANALYSIS_PATH = "/api/analyze-hybrid"
        const val MAX_MESSAGE_LENGTH = 5000
        const val MAX_URL_LENGTH = 2048

        val QR_PAYLOAD_TYPES = setOf(
            "URL",
            "UPI",
            "TEXT",
            "OTHER"
        )

        val QR_RISK_LEVELS = setOf(
            "HIGH",
            "MEDIUM",
            "LOW"
        )

        val URL_PREDICTION_CLASSES = setOf(
            "legitimate",
            "phishing"
        )
    }

    private fun requiredString(
        json: JSONObject,
        field: String
    ): String {
        val value = json.opt(field)

        return (value as? String)
            ?.takeIf { it.isNotBlank() }
            ?.trim()
            ?: throw InvalidAnalysisResponseException(
                "Required field '$field' is missing."
            )
    }
}

internal class UrlConnectionAnalysisTransport(
    private val baseUrl: String
) : AnalysisTransport {

    override fun post(
        path: String,
        body: String
    ): ApiHttpResponse =
        request("POST", path, body)

    override fun post(
        path: String,
        body: String,
        requestId: String
    ): ApiHttpResponse =
        request("POST", path, body, requestId)

    override fun get(path: String): ApiHttpResponse =
        request("GET", path, null)

    private fun request(
        method: String,
        path: String,
        body: String?,
        requestId: String? = null
    ): ApiHttpResponse {
        val connection = URL(
            "${baseUrl.trimEnd('/')}/${path.trimStart('/')}"
        ).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = method
            connection.setRequestProperty(
                "Content-Type",
                "application/json; charset=utf-8"
            )
            connection.setRequestProperty("Accept", "application/json")

            requestId?.let {
                connection.setRequestProperty("X-Request-ID", it)
            }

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

            val responseBody =
                responseStream?.bufferedReader(Charsets.UTF_8)?.use {
                    it.readText()
                } ?: ""

            return ApiHttpResponse(
                statusCode = statusCode,
                body = responseBody,
                requestId = connection.getHeaderField("X-Request-ID")
            )
        } finally {
            connection.disconnect()
        }
    }
}

internal object AnalysisResponseParser {

    fun parseMarathi(
        body: String,
        submittedMessage: String
    ): AnalysisResult {
        val json = try {
            JSONObject(body)
        } catch (error: JSONException) {
            throw InvalidAnalysisResponseException(
                "Response was not a JSON object.",
                error
            )
        }

        if (json.opt("success") != true) {
            throw InvalidAnalysisResponseException(
                "Marathi analysis was not successful."
            )
        }

        if (
            !requiredString(json, "language")
                .equals("Marathi", ignoreCase = true)
        ) {
            throw InvalidAnalysisResponseException(
                "Response language was not Marathi."
            )
        }

        val prediction = requiredString(
            json,
            "prediction"
        ).uppercase(Locale.ROOT)

        if (prediction !in setOf("HAM", "SPAM")) {
            throw InvalidAnalysisResponseException(
                "Unknown Marathi model prediction."
            )
        }

        val classificationType = requiredString(
            json,
            "classification_type"
        )

        if (classificationType != "binary_spam_detection") {
            throw InvalidAnalysisResponseException(
                "Unknown Marathi classification type."
            )
        }

        val modelName = requiredString(json, "model_name")

        val riskLevel = requiredString(
            json,
            "risk_level"
        ).uppercase(Locale.ROOT)

        if (riskLevel !in setOf("HIGH", "MEDIUM", "LOW")) {
            throw InvalidAnalysisResponseException(
                "Unknown risk level."
            )
        }

        val reasonsValue = json.opt("reasons")

        if (reasonsValue !is JSONArray) {
            throw InvalidAnalysisResponseException(
                "Reasons were malformed."
            )
        }

        val reasons = (0 until reasonsValue.length()).map { index ->
            val reason = reasonsValue.opt(index)

            if (reason !is String || reason.isBlank()) {
                throw InvalidAnalysisResponseException(
                    "A reason was malformed."
                )
            }

            reason.trim()
        }

        return AnalysisResult(
            riskLevel = riskLevel,
            assessment = requiredString(json, "message"),
            reasons = reasons,
            recommendedAction = requiredString(
                json,
                "recommended_action"
            ),
            receivedText = optionalString(json, "received_text")
                ?: submittedMessage,
            analysisStatus = "Experimental Marathi spam/ham classification",
            analysisSource = null,
            prediction = prediction,
            classificationType = classificationType,
            modelName = modelName
        )
    }

    fun parse(
        body: String,
        submittedMessage: String
    ): AnalysisResult {
        val json = try {
            JSONObject(body)
        } catch (error: JSONException) {
            throw InvalidAnalysisResponseException(
                "Response was not a JSON object.",
                error
            )
        }

        val riskLevel = requiredString(
            json,
            "risk_level"
        ).uppercase(Locale.ROOT)

        if (riskLevel !in setOf("HIGH", "MEDIUM", "LOW")) {
            throw InvalidAnalysisResponseException(
                "Unknown risk level."
            )
        }

        val reasonsValue = json.opt("reasons")

        val reasons = when (reasonsValue) {
            null, JSONObject.NULL -> emptyList()

            is JSONArray -> (0 until reasonsValue.length()).map { index ->
                val reason = reasonsValue.opt(index)

                if (reason !is String || reason.isBlank()) {
                    throw InvalidAnalysisResponseException(
                        "A reason was malformed."
                    )
                }

                reason.trim()
            }

            else -> throw InvalidAnalysisResponseException(
                "Reasons were malformed."
            )
        }

        val receivedText = optionalString(json, "received_text")
            ?.ifBlank { submittedMessage }
            ?: submittedMessage

        val prediction = optionalString(json, "prediction")

        return AnalysisResult(
            riskLevel = riskLevel,
            assessment = optionalString(json, "message")
                ?: optionalString(json, "user_message")
                ?: prediction
                ?: "The analyzer completed without returning a summary.",
            reasons = reasons,
            recommendedAction = optionalString(
                json,
                "recommended_action"
            ) ?: optionalString(json, "recommendation")
                ?: "Use caution and verify unexpected requests through an official channel.",
            receivedText = receivedText,
            analysisStatus = optionalString(json, "analysis_status")
                ?: optionalString(json, "status"),
            analysisSource = optionalString(json, "analysis_source"),
            prediction = prediction,
            classificationType = optionalString(json, "classification_type"),
            modelName = optionalString(json, "model_name"),
            modelScores = optionalNumberMap(json, "model_scores"),
            secondaryPrediction = optionalString(json, "secondary_prediction"),
            secondarySpamScore = optionalNumber(json, "secondary_spam_score"),
            secondaryStatus = optionalString(json, "secondary_status"),
            secondaryModel = optionalString(json, "secondary_model")
        )
    }

    private fun optionalNumberMap(
        json: JSONObject,
        field: String
    ): Map<String, Double>? {
        val value = json.opt(field)

        if (value == null || value == JSONObject.NULL) return null

        val scores = value as? JSONObject
            ?: throw InvalidAnalysisResponseException(
                "Field '$field' was malformed."
            )

        return scores.keys().asSequence().associateWith { key ->
            val score = scores.opt(key) as? Number
                ?: throw InvalidAnalysisResponseException(
                    "A score in '$field' was malformed."
                )

            score.toDouble().takeIf { it.isFinite() }
                ?: throw InvalidAnalysisResponseException(
                    "A score in '$field' was not finite."
                )
        }
    }

    private fun optionalNumber(
        json: JSONObject,
        field: String
    ): Double? {
        val value = json.opt(field)

        if (value == null || value == JSONObject.NULL) return null

        val number = value as? Number
            ?: throw InvalidAnalysisResponseException(
                "Field '$field' was malformed."
            )

        return number.toDouble().takeIf { it.isFinite() }
            ?: throw InvalidAnalysisResponseException(
                "Field '$field' was not finite."
            )
    }

    fun errorMessage(body: String): String? {
        val json = try {
            JSONObject(body)
        } catch (_: JSONException) {
            return null
        }

        return optionalString(json, "message")
            ?: optionalString(json, "error")
    }

    private fun requiredString(
        json: JSONObject,
        field: String
    ): String {
        return optionalString(json, field)
            ?: throw InvalidAnalysisResponseException(
                "Required field '$field' is missing."
            )
    }

    private fun optionalString(
        json: JSONObject,
        field: String
    ): String? {
        val value = json.opt(field)

        return (value as? String)
            ?.takeIf { it.isNotBlank() }
            ?.trim()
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

        is java.net.ConnectException,
        is java.net.NoRouteToHostException ->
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
