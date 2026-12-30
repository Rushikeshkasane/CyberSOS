package com.example.cybersos.urlscanner.analyzer

import com.example.cybersos.urlscanner.model.UrlAnalysisResult
import com.example.cybersos.urlscanner.model.UrlRiskAssessment
import com.example.cybersos.urlscanner.model.UrlRiskLevel
import com.example.cybersos.urlscanner.model.UrlRiskReason
import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

object UrlContentAnalyzer {

    private val suspiciousUrlKeywords = listOf(
        "account", "bank", "claim", "confirm", "login", "otp", "password",
        "refund", "suspended", "urgent", "verify", "wallet", "tax", "subsidy",
        "reward", "kyc", "card", "aadhaar", "pan", "lottery"
    )

    private val fakeGovOrBankKeywords = listOf(
        "gov", "government", "nic", "sbi", "hdfc", "icici", "pnb", "rbi",
        "incometax", "epfo", "uidai", "police", "customs"
    )

    private val officialGovDomains = setOf(
        "gov.in", "nic.in", "india.gov.in", "gov.uk", "usa.gov", "gov.au"
    )

    private val knownShortenerDomains = setOf(
        "bit.ly", "bit.do", "buff.ly", "cutt.ly", "goo.gl", "is.gd",
        "lnkd.in", "ow.ly", "rb.gy", "rebrand.ly", "short.io", "shorturl.at",
        "t.co", "t.ly", "tiny.cc", "tinyurl.com"
    )

    private val compoundPublicSuffixes = setOf(
        "ac.in", "co.in", "co.jp", "co.nz", "co.uk", "com.au",
        "com.br", "com.cn", "com.mx", "com.sg", "com.tr", "org.uk", "gov.in"
    )

    private val brandDomains = mapOf(
        "amazon" to setOf("amazon.com", "amazon.co.uk", "amazon.in", "amazon.com.au"),
        "apple" to setOf("apple.com"),
        "facebook" to setOf("facebook.com"),
        "google" to setOf("google.com", "google.co.in", "google.co.uk", "google.ca"),
        "instagram" to setOf("instagram.com"),
        "microsoft" to setOf("microsoft.com", "microsoft.co.in"),
        "paypal" to setOf("paypal.com", "paypal.co.uk"),
        "paytm" to setOf("paytm.com"),
        "phonepe" to setOf("phonepe.com"),
        "whatsapp" to setOf("whatsapp.com"),
        "sbi" to setOf("sbi.co.in", "onlinesbi.sbi", "sbi.sbi"),
        "hdfc" to setOf("hdfcbank.com", "hdfc.com")
    )

    fun analyze(inputUrl: String): UrlAnalysisResult {
        val trimmed = inputUrl.trim()
        val normalizedUrl = prepareUrl(trimmed)
        val uri = parseUri(normalizedUrl)

        if (uri == null || uri.host == null) {
            return buildUnknownResult(trimmed, normalizedUrl, "Unable to parse a valid domain or host from the provided URL.")
        }

        val rawHost = uri.host.orEmpty()
        val hostname = normalizeHost(rawHost) ?: rawHost.lowercase(Locale.ROOT)
        val domain = registrableDomain(hostname)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)

        val usesIpAddress = isIpAddress(hostname)
        val isShortener = knownShortenerDomains.any { hostname == it || hostname.endsWith(".$it") }

        val hasPhishingKeywords = suspiciousUrlKeywords.any { keyword ->
            containsKeyword(uri.rawPath.orEmpty() + " " + uri.rawQuery.orEmpty() + " " + hostname, keyword)
        }

        val containsGovOrBankKeyword = fakeGovOrBankKeywords.any { keyword ->
            hostname.contains(keyword)
        }

        val isOfficialGov = officialGovDomains.any { domain == it || domain.endsWith(".$it") }
        val isFakeGovernmentOrBank = containsGovOrBankKeyword && !isOfficialGov && brandDomains.none { (brand, official) ->
            domain in official
        }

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
            if (scheme == "http") {
                add("Uses unencrypted HTTP protocol instead of secure HTTPS.")
            }
            if (usesIpAddress) {
                add("The host is a direct IP address rather than a registered domain name.")
            }
            if (isShortener) {
                add("Uses a known URL shortener service which hides the true destination.")
            }
            if (uri.rawUserInfo != null) {
                add("Contains user authentication credentials before the host name.")
            }
            if (hostname.split('.').any { it.startsWith("xn--", ignoreCase = true) }) {
                add("Hostname contains Punycode characters which may mimic legitimate site names.")
            }
            if (isFakeGovernmentOrBank) {
                add("Hostname contains government or banking keywords outside official registered domains.")
            }
            if (misleadingBrand) {
                add("Hostname resembles a major trusted brand but is hosted on an external domain.")
            }
            if (hostname.split('.').size >= 5) {
                add("Excessive subdomain levels detected, which can obscure the true domain owner.")
            }
            if (uri.port !in listOf(-1, 80, 443)) {
                add("Uses a non-standard port number.")
            }
            if (hasPhishingKeywords) {
                add("URL path or hostname contains common social-engineering or phishing keywords.")
            }
        }

        val riskAssessment = calculateRiskAssessment(
            scheme = scheme,
            usesIpAddress = usesIpAddress,
            isShortener = isShortener,
            isFakeGovOrBank = isFakeGovernmentOrBank,
            misleadingBrand = misleadingBrand,
            indicators = indicators
        )

        return UrlAnalysisResult(
            originalUrl = inputUrl,
            normalizedUrl = normalizedUrl,
            domain = domain,
            hostname = hostname,
            scheme = scheme,
            usesIpAddress = usesIpAddress,
            isKnownShortener = isShortener,
            isPhishingPattern = hasPhishingKeywords || misleadingBrand,
            isFakeGovernmentOrBank = isFakeGovernmentOrBank,
            indicators = indicators.distinct(),
            riskAssessment = riskAssessment
        )
    }

    private fun calculateRiskAssessment(
        scheme: String?,
        usesIpAddress: Boolean,
        isShortener: Boolean,
        isFakeGovOrBank: Boolean,
        misleadingBrand: Boolean,
        indicators: List<String>
    ): UrlRiskAssessment {
        val reasons = mutableListOf<UrlRiskReason>()

        indicators.forEach { desc ->
            val points = when {
                desc.contains("government or banking keywords") -> 45
                desc.contains("trusted brand") -> 40
                desc.contains("user authentication credentials") -> 35
                desc.contains("direct IP address") -> 30
                desc.contains("URL shortener service") -> 25
                desc.contains("Punycode") -> 25
                desc.contains("non-standard port") -> 15
                desc.contains("unencrypted HTTP") -> 15
                desc.contains("Excessive subdomain") -> 10
                desc.contains("phishing keywords") -> 10
                else -> 5
            }
            reasons.add(UrlRiskReason(desc, points))
        }

        val score = reasons.sumOf { it.points }.coerceIn(0, 100)
        val level = when {
            score >= 60 -> UrlRiskLevel.HIGH
            score >= 30 -> UrlRiskLevel.MEDIUM
            score > 0 -> UrlRiskLevel.LOW
            else -> UrlRiskLevel.LOW
        }

        val recommendations = buildList {
            if (level == UrlRiskLevel.HIGH) {
                add("Avoid visiting this website and do not enter any credentials or payment information.")
            }
            if (isFakeGovOrBank || misleadingBrand) {
                add("Always verify government and banking links through official portals directly.")
            }
            if (isShortener) {
                add("Expand shortened links independently to verify destination safety.")
            }
            if (scheme == "http") {
                add("Prefer websites using secure HTTPS encryption.")
            }
            if (isEmpty()) {
                add("Verify website details independently before submitting sensitive data.")
            }
        }

        return UrlRiskAssessment(
            score = score,
            level = level,
            reasons = reasons,
            recommendations = recommendations,
            isLimited = false
        )
    }

    private fun buildUnknownResult(
        originalUrl: String,
        normalizedUrl: String,
        reason: String
    ): UrlAnalysisResult {
        return UrlAnalysisResult(
            originalUrl = originalUrl,
            normalizedUrl = normalizedUrl,
            domain = "",
            hostname = "",
            scheme = null,
            usesIpAddress = false,
            isKnownShortener = false,
            isPhishingPattern = false,
            isFakeGovernmentOrBank = false,
            indicators = listOf(reason),
            riskAssessment = UrlRiskAssessment(
                score = 0,
                level = UrlRiskLevel.UNKNOWN,
                reasons = listOf(UrlRiskReason(reason, 0)),
                recommendations = listOf("Exercise caution. Do not enter personal details on unverified web links."),
                isLimited = true
            )
        )
    }

    private fun prepareUrl(input: String): String {
        val trimmed = input.trim()
        return if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            "https://$trimmed"
        } else {
            trimmed
        }
    }

    private fun parseUri(value: String): URI? =
        try {
            URI(value)
        } catch (_: URISyntaxException) {
            null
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

    private fun containsKeyword(text: String, keyword: String): Boolean =
        Regex("""(?i)\b${Regex.escape(keyword)}\b""").containsMatchIn(text)
}
