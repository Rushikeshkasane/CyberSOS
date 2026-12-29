package com.example.cybersos

import android.content.Context
import android.os.Bundle
import java.math.BigDecimal
import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

internal enum class QrContentType {
    URL,
    UPI,
    TEXT,
    OTHER
}

internal enum class QrProcessingStatus {
    CLASSIFIED
}

internal enum class QrRiskLevel {
    LOW,
    MEDIUM,
    HIGH
}

internal data class QrRiskReason(
    val description: String,
    val points: Int
)

internal data class QrRiskAssessment(
    val score: Int,
    val level: QrRiskLevel,
    val reasons: List<QrRiskReason>,
    val recommendations: List<String>,
    val isLimited: Boolean
)

internal data class QrUrlInfo(
    val payload: String,
    val hostname: String,
    val domain: String,
    val scheme: String?,
    val usesIpAddress: Boolean,
    val isKnownShortener: Boolean,
    val indicators: List<String>
)

internal data class QrUpiInfo(
    val payeeAddress: String?,
    val payeeName: String?,
    val amount: String?,
    val currency: String?,
    val transactionNote: String?
)

internal data class QrContentAnalysis(
    val originalPayload: String,
    val payloadType: QrContentType,
    val extractedDomain: String?,
    val urlScheme: String?,
    val urls: List<QrUrlInfo>,
    val upiDetails: QrUpiInfo?,
    val suspiciousIndicators: List<String>,
    val processingStatus: QrProcessingStatus,
    val riskAssessment: QrRiskAssessment
)

internal object QrContentAnalyzer {
    private val bareWebAddress = Regex(
        """(?i)^(?:www\.)?(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,}(?::\d+)?(?:[/?#].*)?$"""
    )
    private val embeddedWebAddress = Regex(
        """(?i)(?:https?://|www\.)[^\s<>"']+|(?<![@\w.-])(?:[a-z0-9-]+\.)+[a-z]{2,}(?::\d+)?(?:/[^\s<>"']*)?"""
    )
    private val upiPaymentAddress = Regex("""(?i)^upi://pay(?:[/?#]|$)""")
    private val suspiciousUrlKeywords = listOf(
        "account", "bank", "claim", "confirm", "login", "otp", "password",
        "refund", "suspended", "urgent", "verify", "wallet"
    )
    private val suspiciousTextKeywords = listOf(
        "account", "bank", "blocked", "claim", "click here", "confirm",
        "login", "otp", "password", "prize", "refund", "suspended",
        "urgent", "verification", "verify", "winner"
    )
    private val credentialRequest = Regex(
        """(?is)\b(?:ask|request|share|send|provide|enter|submit|reveal|give|tell|type|confirm)\b.{0,40}\b(?:otp|one[\s-]?time\s+password|pin|password|bank(?:ing)?\s+credentials|cvv|card\s+(?:number|details))\b"""
    )
    private val negatedCredentialRequest = Regex(
        """(?i)(?:\bnever|\bdo\s+not|\bdon't|\bavoid|\bshould\s+not)\s*$"""
    )
    private val urgentOrThreateningPhrases = listOf(
        "account blocked", "account locked", "account suspended", "act now",
        "arrest", "arrested", "final warning", "immediately", "legal action", "limited time",
        "police action", "urgent", "within 24 hours"
    )
    private val paymentInstructionPhrases = listOf(
        "claim refund", "collect request", "enter pin", "enter your upi pin",
        "make payment", "pay immediately", "pay now", "pay to receive",
        "processing fee", "scan and pay", "send money", "share otp",
        "transfer money"
    )
    private val knownShortenerDomains = setOf(
        "bit.ly",
        "bit.do",
        "buff.ly",
        "cutt.ly",
        "goo.gl",
        "is.gd",
        "lnkd.in",
        "ow.ly",
        "rb.gy",
        "rebrand.ly",
        "short.io",
        "shorturl.at",
        "t.co",
        "t.ly",
        "tiny.cc",
        "tinyurl.com"
    )
    private val compoundPublicSuffixes = setOf(
        "ac.in", "co.in", "co.jp", "co.nz", "co.uk", "com.au",
        "com.br", "com.cn", "com.mx", "com.sg", "com.tr", "org.uk"
    )
    private val brandDomains = mapOf(
        "amazon" to setOf("amazon.com", "amazon.co.uk", "amazon.in", "amazon.com.au"),
        "apple" to setOf("apple.com"),
        "facebook" to setOf("facebook.com"),
        "google" to setOf("google.com", "google.co.in", "google.co.uk", "google.ca", "google.com.au"),
        "instagram" to setOf("instagram.com"),
        "microsoft" to setOf("microsoft.com", "microsoft.co.uk", "microsoft.co.in"),
        "paypal" to setOf("paypal.com", "paypal.co.uk", "paypal.ca", "paypal.com.au"),
        "paytm" to setOf("paytm.com"),
        "phonepe" to setOf("phonepe.com"),
        "whatsapp" to setOf("whatsapp.com")
    )

    fun analyze(payload: String): QrContentAnalysis {
        val trimmed = payload.trim()
        val upiDetails = parseUpi(trimmed)
        val primaryUrl = if (upiDetails == null) parseWebUrl(trimmed) else null
        val parsedUri = parseUri(trimmed)
        val unsupportedUriScheme = parsedUri?.scheme != null &&
            !parsedUri.scheme.equals("http", ignoreCase = true) &&
            !parsedUri.scheme.equals("https", ignoreCase = true) &&
            upiDetails == null
        val malformedWebUrl = Regex("""(?i)^https?://""").containsMatchIn(trimmed) &&
            primaryUrl == null
        val urls = when {
            upiDetails != null -> emptyList()
            primaryUrl != null -> listOf(primaryUrl)
            else -> findEmbeddedUrls(trimmed)
        }

        val type = when {
            upiDetails != null -> QrContentType.UPI
            primaryUrl != null -> QrContentType.URL
            unsupportedUriScheme || malformedWebUrl -> QrContentType.OTHER
            containsPlainText(trimmed) -> QrContentType.TEXT
            else -> QrContentType.OTHER
        }
        val indicators = when (type) {
            QrContentType.URL -> primaryUrl?.indicators.orEmpty()
            QrContentType.UPI -> upiDetails?.transactionNote
                ?.let(::textIndicators)
                .orEmpty()
            QrContentType.TEXT -> buildList {
                addAll(textIndicators(trimmed))
                urls.forEach { url ->
                    url.indicators.forEach { add("Embedded URL: $it") }
                }
            }.distinct()
            QrContentType.OTHER -> emptyList()
        } + upiDetails?.let(::upiIndicators).orEmpty()

        val analysis = QrContentAnalysis(
            originalPayload = payload,
            payloadType = type,
            extractedDomain = urls.firstOrNull()?.domain,
            urlScheme = urls.firstOrNull()?.scheme,
            urls = urls,
            upiDetails = upiDetails,
            suspiciousIndicators = indicators.distinct(),
            processingStatus = QrProcessingStatus.CLASSIFIED,
            riskAssessment = QrRiskAssessment(
                score = 0,
                level = QrRiskLevel.LOW,
                reasons = emptyList(),
                recommendations = emptyList(),
                isLimited = false
            )
        )
        return analysis.copy(riskAssessment = QrRiskAssessor.assess(analysis))
    }

    private fun containsPlainText(payload: String): Boolean =
        payload.any { !it.isWhitespace() && !it.isISOControl() }

    private fun parseUpi(payload: String): QrUpiInfo? {
        if (!upiPaymentAddress.containsMatchIn(payload)) return null
        val uri = parseUri(payload) ?: return null
        if (!uri.scheme.equals("upi", ignoreCase = true) ||
            !uri.rawAuthority.equals("pay", ignoreCase = true)
        ) {
            return null
        }
        val parameters = uri.rawQuery
            .orEmpty()
            .split('&')
            .filter { it.isNotEmpty() }
            .mapNotNull { parameter ->
                val separator = parameter.indexOf('=')
                val key = decodeQueryPart(
                    if (separator < 0) parameter else parameter.substring(0, separator)
                )
                if (key.isBlank()) return@mapNotNull null
                val value = decodeQueryPart(
                    if (separator < 0) "" else parameter.substring(separator + 1)
                )
                key.lowercase(Locale.ROOT) to value
            }
            .toMap()
        return QrUpiInfo(
            payeeAddress = parameters["pa"]?.takeIf { it.isNotBlank() },
            payeeName = parameters["pn"]?.takeIf { it.isNotBlank() },
            amount = parameters["am"]?.takeIf { it.isNotBlank() },
            currency = parameters["cu"]?.takeIf { it.isNotBlank() },
            transactionNote = parameters["tn"]?.takeIf { it.isNotBlank() }
        )
    }

    private fun decodeQueryPart(value: String): String =
        try {
            URLDecoder.decode(value, StandardCharsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            value
        }

    private fun parseWebUrl(value: String): QrUrlInfo? {
        val input = value.trim()
        if (input.isEmpty()) return null
        val sourceUri = parseUri(input)
        val sourceScheme = sourceUri?.scheme?.lowercase(Locale.ROOT)
        val uri = when (sourceScheme) {
            "http", "https" -> sourceUri
            null -> {
                if (!bareWebAddress.matches(input)) return null
                parseUri("https://$input")
            }
            else -> return null
        } ?: return null

        val rawHost = extractHost(uri) ?: return null
        val hostname = normalizeHost(rawHost) ?: return null
        val domain = registrableDomain(hostname)
        val isIpAddress = isIpAddress(hostname)
        val isShortener = knownShortenerDomains.any { hostname == it || hostname.endsWith(".$it") }
        val misleadingBrand = brandDomains.any { (brand, officialDomains) ->
            val brandLikeLabel = hostname.split('.').any { label ->
                label.lowercase(Locale.ROOT)
                    .replace('0', 'o')
                    .replace('1', 'l')
                    .replace('3', 'e')
                    .replace('5', 's')
                    .replace("-", "")
                    .contains(brand)
            }
            brandLikeLabel && domain !in officialDomains
        }
        val indicators = buildList {
            if (sourceScheme == "http") {
                add("Uses HTTP, which does not encrypt the connection.")
            }
            if (isIpAddress) {
                add("The URL host is an IP address rather than a named domain.")
            }
            if (isShortener) {
                add("Uses a known URL shortener, so the final destination is not visible here.")
            }
            if (uri.rawUserInfo != null) {
                add("Contains user information before the URL host, which can disguise the destination.")
            }
            if (hostname.split('.').any { it.startsWith("xn--", ignoreCase = true) }) {
                add("The hostname contains an internationalized (Punycode) label.")
            }
            if (misleadingBrand) {
                add("Hostname contains brand-like text outside a commonly matching domain; verify the exact domain.")
            }
            if (hostname.split('.').size >= 5) {
                add("Hostname has many subdomain levels, which can obscure the registered domain.")
            }
            if (hostname.split('.').any { label ->
                    !label.startsWith("xn--") &&
                        (label.startsWith('-') || label.endsWith('-') || "--" in label)
                }
            ) {
                add("Hostname contains unusual hyphen placement.")
            }
            if (uri.port !in listOf(-1, 80, 443)) {
                add("Uses a non-standard port.")
            }
            suspiciousUrlKeywords.forEach { keyword ->
                if (containsKeyword(uri.rawPath.orEmpty() + " " + uri.rawQuery.orEmpty(), keyword)) {
                    add("URL path or query contains the keyword \"$keyword\".")
                }
            }
        }
        return QrUrlInfo(
            payload = value,
            hostname = hostname,
            domain = domain,
            scheme = sourceScheme,
            usesIpAddress = isIpAddress,
            isKnownShortener = isShortener,
            indicators = indicators
        )
    }

    private fun findEmbeddedUrls(text: String): List<QrUrlInfo> =
        embeddedWebAddress.findAll(text)
            .map { match -> match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}') }
            .filter { it.isNotBlank() }
            .mapNotNull(::parseWebUrl)
            .distinctBy { it.payload.lowercase(Locale.ROOT) }
            .toList()

    private fun textIndicators(text: String): List<String> = buildList {
        suspiciousTextKeywords.forEach { keyword ->
            if (containsKeyword(text, keyword)) {
                add("Contains social-engineering keyword \"$keyword\".")
            }
        }
        paymentInstructionPhrases.forEach { phrase ->
            if (containsKeyword(text, phrase)) {
                add("Contains payment instruction \"$phrase\"; verify payment requests independently.")
            }
        }
        credentialRequest.findAll(text).forEach { match ->
            val prefixStart = (match.range.first - 24).coerceAtLeast(0)
            val prefix = text.substring(prefixStart, match.range.first)
            if (!negatedCredentialRequest.containsMatchIn(prefix)) {
                add("Requests an OTP, PIN, password, or banking/card credential.")
            }
        }
        urgentOrThreateningPhrases.forEach { phrase ->
            if (containsKeyword(text, phrase)) {
                add("Contains urgent or threatening language: \"$phrase\".")
            }
        }
    }

    private fun upiIndicators(details: QrUpiInfo): List<String> = buildList {
        val address = details.payeeAddress
        if (address == null) {
            add("UPI payee address (pa) is missing; the recipient cannot be identified from this payload.")
        } else if (!Regex("""(?i)^[a-z0-9._-]{2,}@[a-z0-9.-]{2,}$""").matches(address)) {
            add("UPI payee address has an unusual format; verify it independently.")
        }
        if (details.payeeName == null) {
            add("Recipient name (pn) is not encoded; verify the recipient before paying.")
        }
        val amount = details.amount
        if (amount == null) {
            add("Payment amount (am) is not encoded; confirm the amount before approving.")
        } else if (amount.toBigDecimalOrNull()?.compareTo(BigDecimal.ZERO)?.let { it > 0 } != true) {
            add("UPI amount is not a positive numeric value; verify it before approving.")
        }
        if (details.currency != null &&
            !Regex("""(?i)^[a-z]{3}$""").matches(details.currency)
        ) {
            add("Currency code has an unusual format; verify the currency before paying.")
        }
    }

    private fun containsKeyword(text: String, keyword: String): Boolean =
        Regex("""(?i)\b${Regex.escape(keyword)}\b""").containsMatchIn(text)

    private fun parseUri(value: String): URI? =
        try {
            URI(value)
        } catch (_: URISyntaxException) {
            null
        }

    private fun extractHost(uri: URI): String? {
        uri.host?.let { return it }
        val authority = uri.rawAuthority ?: return null
        val hostAndPort = authority.substringAfterLast('@')
        if (hostAndPort.startsWith("[")) {
            val closeBracket = hostAndPort.indexOf(']')
            return hostAndPort.takeIf { closeBracket > 0 }?.substring(1, closeBracket)
        }
        val lastColon = hostAndPort.lastIndexOf(':')
        return if (lastColon > 0 && hostAndPort.substring(lastColon + 1).all(Char::isDigit)) {
            hostAndPort.substring(0, lastColon)
        } else {
            hostAndPort
        }
    }

    private fun normalizeHost(host: String): String? {
        val trimmed = host.trim().trimEnd('.').removeSurrounding("[", "]")
        if (trimmed.isEmpty()) return null
        return try {
            if (trimmed.contains(':')) {
                trimmed.lowercase(Locale.ROOT)
            } else {
                IDN.toASCII(trimmed).lowercase(Locale.ROOT)
            }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun registrableDomain(hostname: String): String {
        if (isIpAddress(hostname)) return hostname
        val labels = hostname.split('.')
        if (labels.size < 2) return hostname
        val suffix = labels.takeLast(2).joinToString(".")
        val domainLabels = if (suffix in compoundPublicSuffixes) 3 else 2
        return labels.takeLast(domainLabels.coerceAtMost(labels.size)).joinToString(".")
    }

    private fun isIpAddress(hostname: String): Boolean {
        val unwrapped = hostname.removeSurrounding("[", "]")
        if (unwrapped.contains(':')) {
            return unwrapped.matches(Regex("""(?i)[0-9a-f:]+""")) &&
                unwrapped.count { it == ':' } >= 2
        }
        val octets = unwrapped.split('.')
        return octets.size == 4 && octets.all { octet ->
            octet.isNotEmpty() &&
                octet.all(Char::isDigit) &&
                octet.toIntOrNull()?.let { it in 0..255 } == true
        }
    }
}

internal object QrRiskAssessor {
    fun assess(analysis: QrContentAnalysis): QrRiskAssessment {
        val reasons = analysis.suspiciousIndicators
            .distinct()
            .mapNotNull { description ->
                val points = pointsFor(description)
                if (points == 0) null else QrRiskReason(description, points)
            }
            .toMutableList()
        val isLimited = analysis.payloadType == QrContentType.OTHER
        if (isLimited) {
            reasons += QrRiskReason(
                description = "Payload format is unsupported; this limited analysis cannot establish safety.",
                points = 35
            )
        }

        val score = reasons.sumOf { it.points }.coerceIn(0, 100)
        val level = when {
            score >= HIGH_RISK_THRESHOLD -> QrRiskLevel.HIGH
            score >= MEDIUM_RISK_THRESHOLD -> QrRiskLevel.MEDIUM
            else -> QrRiskLevel.LOW
        }
        return QrRiskAssessment(
            score = score,
            level = level,
            reasons = reasons,
            recommendations = recommendationsFor(analysis, reasons, isLimited),
            isLimited = isLimited
        )
    }

    private fun pointsFor(description: String): Int {
        val indicator = description
            .removePrefix("Embedded URL: ")
            .lowercase(Locale.ROOT)
        return when {
            indicator.startsWith("requests an otp") -> 65
            indicator.startsWith("contains payment instruction") -> 30
            indicator.startsWith("contains urgent or threatening language") -> 25
            indicator.startsWith("hostname contains brand-like text") -> 35
            indicator.startsWith("upi payee address (pa) is missing") -> 30
            indicator.startsWith("upi payee address has an unusual format") -> 25
            indicator.startsWith("upi amount is not a positive") -> 25
            indicator.contains("user information before the url host") -> 35
            indicator.contains("known url shortener") -> 30
            indicator.contains("ip address rather than a named domain") -> 30
            indicator.contains("punycode") -> 20
            indicator.contains("non-standard port") -> 15
            indicator.contains("many subdomain levels") -> 10
            indicator.contains("unusual hyphen placement") -> 10
            indicator.startsWith("uses http") -> 10
            indicator.startsWith("url path or query contains") -> 8
            indicator.startsWith("contains social-engineering keyword") -> 8
            indicator.startsWith("recipient name (pn) is not encoded") -> 5
            indicator.startsWith("payment amount (am) is not encoded") -> 5
            indicator.startsWith("currency code has an unusual format") -> 15
            else -> 0
        }
    }

    private fun recommendationsFor(
        analysis: QrContentAnalysis,
        reasons: List<QrRiskReason>,
        isLimited: Boolean
    ): List<String> = buildList {
        val descriptions = reasons.map { it.description.lowercase(Locale.ROOT) }
        if (isLimited) {
            add("Treat unsupported content as unassessed; do not interact with it based on this score.")
        }
        if (descriptions.any { it.startsWith("requests an otp") }) {
            add("Never share OTPs, PINs, passwords, or banking/card credentials in response to a QR message.")
        }
        if (analysis.payloadType == QrContentType.UPI) {
            add("Before approving, verify the recipient and amount in your payment app; the encoded payee is unverified.")
        }
        if (descriptions.any { it.contains("known url shortener") }) {
            add("Check the final destination independently before opening a shortened link.")
        }
        if (descriptions.any { it.startsWith("uses http") }) {
            add("Prefer a trusted HTTPS destination; HTTP traffic is not encrypted.")
        }
        if (isEmpty()) {
            add("Verify the destination or payment details independently; this rule-based score is not a safety guarantee.")
        } else {
            add("Do not open URLs or approve payments solely because of this analysis.")
        }
    }

    private const val MEDIUM_RISK_THRESHOLD = 30
    private const val HIGH_RISK_THRESHOLD = 60
}

internal fun QrContentAnalysis.toBundle(): Bundle = Bundle().apply {
    putString(QR_BUNDLE_PAYLOAD, originalPayload)
    putString(QR_BUNDLE_TYPE, payloadType.name)
    putString(QR_BUNDLE_DOMAIN, extractedDomain)
    putString(QR_BUNDLE_SCHEME, urlScheme)
    putString(QR_BUNDLE_STATUS, processingStatus.name)
    putStringArrayList(QR_BUNDLE_INDICATORS, ArrayList(suspiciousIndicators))
    putInt(QR_BUNDLE_RISK_SCORE, riskAssessment.score)
    putString(QR_BUNDLE_RISK_LEVEL, riskAssessment.level.name)
    putBoolean(QR_BUNDLE_RISK_LIMITED, riskAssessment.isLimited)
    putStringArrayList(
        QR_BUNDLE_RISK_RECOMMENDATIONS,
        ArrayList(riskAssessment.recommendations)
    )
    putParcelableArrayList(
        QR_BUNDLE_RISK_REASONS,
        ArrayList(riskAssessment.reasons.map { reason ->
            Bundle().apply {
                putString(QR_BUNDLE_RISK_REASON_TEXT, reason.description)
                putInt(QR_BUNDLE_RISK_REASON_POINTS, reason.points)
            }
        })
    )
    putParcelableArrayList(
        QR_BUNDLE_URLS,
        ArrayList(urls.map { url ->
            Bundle().apply {
                putString(QR_BUNDLE_URL_PAYLOAD, url.payload)
                putString(QR_BUNDLE_URL_HOST, url.hostname)
                putString(QR_BUNDLE_URL_DOMAIN, url.domain)
                putString(QR_BUNDLE_URL_SCHEME, url.scheme)
                putBoolean(QR_BUNDLE_URL_IS_IP, url.usesIpAddress)
                putBoolean(QR_BUNDLE_URL_IS_SHORTENER, url.isKnownShortener)
                putStringArrayList(QR_BUNDLE_URL_INDICATORS, ArrayList(url.indicators))
            }
        })
    )
    upiDetails?.let { upi ->
        putBundle(
            QR_BUNDLE_UPI,
            Bundle().apply {
                putString(QR_BUNDLE_UPI_ADDRESS, upi.payeeAddress)
                putString(QR_BUNDLE_UPI_NAME, upi.payeeName)
                putString(QR_BUNDLE_UPI_AMOUNT, upi.amount)
                putString(QR_BUNDLE_UPI_CURRENCY, upi.currency)
                putString(QR_BUNDLE_UPI_NOTE, upi.transactionNote)
            }
        )
    }
}

@Suppress("DEPRECATION")
internal fun Bundle.toQrContentAnalysis(): QrContentAnalysis {
    val urls = getParcelableArrayList<Bundle>(QR_BUNDLE_URLS)
        .orEmpty()
        .map { url ->
            QrUrlInfo(
                payload = url.getString(QR_BUNDLE_URL_PAYLOAD).orEmpty(),
                hostname = url.getString(QR_BUNDLE_URL_HOST).orEmpty(),
                domain = url.getString(QR_BUNDLE_URL_DOMAIN).orEmpty(),
                scheme = url.getString(QR_BUNDLE_URL_SCHEME),
                usesIpAddress = url.getBoolean(QR_BUNDLE_URL_IS_IP),
                isKnownShortener = url.getBoolean(QR_BUNDLE_URL_IS_SHORTENER),
                indicators = url.getStringArrayList(QR_BUNDLE_URL_INDICATORS).orEmpty()
            )
        }
    val upi = getBundle(QR_BUNDLE_UPI)?.let { details ->
        QrUpiInfo(
            payeeAddress = details.getString(QR_BUNDLE_UPI_ADDRESS),
            payeeName = details.getString(QR_BUNDLE_UPI_NAME),
            amount = details.getString(QR_BUNDLE_UPI_AMOUNT),
            currency = details.getString(QR_BUNDLE_UPI_CURRENCY),
            transactionNote = details.getString(QR_BUNDLE_UPI_NOTE)
        )
    }
    val riskReasons = getParcelableArrayList<Bundle>(QR_BUNDLE_RISK_REASONS)
        .orEmpty()
        .map { reason ->
            QrRiskReason(
                description = reason.getString(QR_BUNDLE_RISK_REASON_TEXT).orEmpty(),
                points = reason.getInt(QR_BUNDLE_RISK_REASON_POINTS)
            )
        }
    return QrContentAnalysis(
        originalPayload = getString(QR_BUNDLE_PAYLOAD).orEmpty(),
        payloadType = QrContentType.valueOf(
            getString(QR_BUNDLE_TYPE) ?: QrContentType.OTHER.name
        ),
        extractedDomain = getString(QR_BUNDLE_DOMAIN),
        urlScheme = getString(QR_BUNDLE_SCHEME),
        urls = urls,
        upiDetails = upi,
        suspiciousIndicators = getStringArrayList(QR_BUNDLE_INDICATORS).orEmpty(),
        processingStatus = QrProcessingStatus.valueOf(
            getString(QR_BUNDLE_STATUS) ?: QrProcessingStatus.CLASSIFIED.name
        ),
        riskAssessment = QrRiskAssessment(
            score = getInt(QR_BUNDLE_RISK_SCORE).coerceIn(0, 100),
            level = QrRiskLevel.valueOf(
                getString(QR_BUNDLE_RISK_LEVEL) ?: QrRiskLevel.LOW.name
            ),
            reasons = riskReasons,
            recommendations = getStringArrayList(QR_BUNDLE_RISK_RECOMMENDATIONS).orEmpty(),
            isLimited = getBoolean(QR_BUNDLE_RISK_LIMITED)
        )
    )
}

internal fun QrContentAnalysis.formatExtractedInformation(context: Context): String {
    val notProvided = context.getString(R.string.qr_not_provided)
    val yes = context.getString(R.string.qr_yes)
    val no = context.getString(R.string.qr_no)
    val information = when (payloadType) {
        QrContentType.URL -> {
            val url = urls.firstOrNull()
            if (url == null) {
                context.getString(R.string.qr_url_host_missing)
            } else {
                context.getString(
                    R.string.qr_url_info_format,
                    url.hostname,
                    url.domain,
                    url.scheme ?: notProvided,
                    if (url.usesIpAddress) yes else no,
                    if (url.isKnownShortener) yes else no
                )
            }
        }
        QrContentType.UPI -> {
            val upi = upiDetails
            if (upi == null) {
                context.getString(R.string.qr_upi_details_missing)
            } else {
                context.getString(
                    R.string.qr_upi_analysis_format,
                    upi.payeeAddress ?: notProvided,
                    upi.payeeName ?: notProvided,
                    upi.amount ?: notProvided,
                    upi.currency ?: notProvided,
                    upi.transactionNote ?: notProvided
                )
            }
        }
        QrContentType.TEXT -> {
            if (urls.isEmpty()) {
                context.getString(R.string.qr_no_embedded_urls)
            } else {
                urls.joinToString(separator = "\n\n") { url ->
                    context.getString(
                        R.string.qr_embedded_url_format,
                        url.payload,
                        url.hostname,
                        url.domain,
                        url.scheme ?: notProvided
                    )
                }
            }
        }
        QrContentType.OTHER -> context.getString(R.string.qr_other_extracted_info)
    }
    return context.getString(
        R.string.qr_classification_status_format,
        processingStatus.name,
        information
    )
}

private const val QR_BUNDLE_PAYLOAD = "payload"
private const val QR_BUNDLE_TYPE = "type"
private const val QR_BUNDLE_DOMAIN = "domain"
private const val QR_BUNDLE_SCHEME = "scheme"
private const val QR_BUNDLE_STATUS = "status"
private const val QR_BUNDLE_INDICATORS = "indicators"
private const val QR_BUNDLE_URLS = "urls"
private const val QR_BUNDLE_URL_PAYLOAD = "url_payload"
private const val QR_BUNDLE_URL_HOST = "url_host"
private const val QR_BUNDLE_URL_DOMAIN = "url_domain"
private const val QR_BUNDLE_URL_SCHEME = "url_scheme"
private const val QR_BUNDLE_URL_IS_IP = "url_is_ip"
private const val QR_BUNDLE_URL_IS_SHORTENER = "url_is_shortener"
private const val QR_BUNDLE_URL_INDICATORS = "url_indicators"
private const val QR_BUNDLE_UPI = "upi"
private const val QR_BUNDLE_UPI_ADDRESS = "upi_address"
private const val QR_BUNDLE_UPI_NAME = "upi_name"
private const val QR_BUNDLE_UPI_AMOUNT = "upi_amount"
private const val QR_BUNDLE_UPI_CURRENCY = "upi_currency"
private const val QR_BUNDLE_UPI_NOTE = "upi_note"
private const val QR_BUNDLE_RISK_SCORE = "risk_score"
private const val QR_BUNDLE_RISK_LEVEL = "risk_level"
private const val QR_BUNDLE_RISK_LIMITED = "risk_limited"
private const val QR_BUNDLE_RISK_RECOMMENDATIONS = "risk_recommendations"
private const val QR_BUNDLE_RISK_REASONS = "risk_reasons"
private const val QR_BUNDLE_RISK_REASON_TEXT = "risk_reason_text"
private const val QR_BUNDLE_RISK_REASON_POINTS = "risk_reason_points"
