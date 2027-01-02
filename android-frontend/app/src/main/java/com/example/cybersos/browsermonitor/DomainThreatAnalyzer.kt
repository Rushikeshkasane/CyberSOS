package com.example.cybersos.browsermonitor

import java.net.IDN
import java.util.Locale
import kotlin.math.abs

enum class DomainRiskLevel(val displayLabel: String) {
    SAFE("Safe"),
    SUSPICIOUS("Suspicious"),
    HIGH_RISK("High Risk"),
    UNKNOWN("Unknown")
}

enum class EvidenceStrength(val displayLabel: String) {
    STRONG("Strong"),
    MODERATE("Moderate"),
    WEAK("Weak"),
    INSUFFICIENT("Insufficient")
}

enum class DomainAnalysisSource(val displayLabel: String) {
    LOCAL_RULE_BASED("Local rule-based analyzer"),
    INTELLIGENCE_BACKED("Threat intelligence feed")
}

data class DomainAnalysisResult(
    val domain: String,
    val riskLevel: DomainRiskLevel,
    val reasons: List<String>,
    val recommendedAction: String,
    val timestampMillis: Long,
    val analysisSource: DomainAnalysisSource,
    val evidenceStrength: EvidenceStrength,
    val queryType: Int = BrowserMonitorConfig.DNS_TYPE_A,
    val score: Int = 0
)

/**
 * Dedicated domain-only threat analyzer for Browser Threat Monitor.
 *
 * Design principles:
 * - Never prepends "https://" or fabricates a full URL from a domain name.
 * - Never treats absence of suspicious indicators as proof of safety (returns UNKNOWN).
 * - Returns SAFE only when positive evidence supports low risk (verified official domain with
 *   no anomalous structure).
 * - Does not automatically mark URL shorteners, raw IP hosts, or single auth/bank keywords as
 *   HIGH_RISK; uses transparent, explainable, score-weighted rules.
 * - Honestly labels all results as [DomainAnalysisSource.LOCAL_RULE_BASED] because no external
 *   malicious-domain threat-intelligence feed is integrated in V1.
 */
object DomainThreatAnalyzer {

    private val compoundPublicSuffixes = setOf(
        "ac.in", "co.in", "co.jp", "co.nz", "co.uk", "com.au",
        "com.br", "com.cn", "com.mx", "com.sg", "com.tr", "edu.in",
        "gov.in", "gov.uk", "net.in", "nic.in", "org.in", "org.uk"
    )

    private val officialGovernmentSuffixes = setOf(
        "gov.in", "nic.in", "gov.uk", "usa.gov", "gov.au", "mil"
    )

    private val knownShortenerDomains = setOf(
        "bit.ly", "bit.do", "buff.ly", "cutt.ly", "goo.gl", "is.gd",
        "lnkd.in", "ow.ly", "rb.gy", "rebrand.ly", "short.io", "shorturl.at",
        "t.co", "t.ly", "tiny.cc", "tinyurl.com"
    )

    private val suspiciousTlds = setOf(
        "xyz", "top", "click", "link", "zip", "mov", "gq", "tk", "ml", "cf",
        "ga", "buzz", "rest", "icu", "work", "support", "loan", "shop", "live"
    )

    private val sensitiveAuthKeywords = setOf(
        "login", "signin", "sign-in", "verify", "verification", "secure",
        "account", "password", "passcode", "otp", "kyc", "update", "confirm",
        "suspend", "suspended", "unlock", "recover", "wallet", "refund", "claim"
    )

    private val financialAndGovKeywords = setOf(
        "bank", "banking", "netbanking", "upi", "aadhaar", "pan", "incometax",
        "epfo", "uidai", "rbi", "police", "customs", "tax", "subsidy", "gov",
        "government"
    )

    private val brandOfficialDomains: Map<String, Set<String>> = mapOf(
        "google" to setOf("google.com", "google.co.in", "google.co.uk", "google.ca", "gstatic.com", "googleapis.com", "googleusercontent.com", "youtube.com", "ytimg.com"),
        "microsoft" to setOf("microsoft.com", "microsoft.co.in", "live.com", "outlook.com", "office.com", "azure.com", "windows.com"),
        "apple" to setOf("apple.com", "icloud.com", "mzstatic.com"),
        "amazon" to setOf("amazon.com", "amazon.in", "amazon.co.uk", "amazon.com.au", "amazonaws.com"),
        "paypal" to setOf("paypal.com", "paypal.co.uk"),
        "facebook" to setOf("facebook.com", "fb.com", "fbcdn.net"),
        "instagram" to setOf("instagram.com", "cdninstagram.com"),
        "whatsapp" to setOf("whatsapp.com", "whatsapp.net"),
        "paytm" to setOf("paytm.com", "paytmbank.com"),
        "phonepe" to setOf("phonepe.com"),
        "sbi" to setOf("sbi.co.in", "onlinesbi.sbi", "sbi.sbi"),
        "hdfc" to setOf("hdfcbank.com", "hdfc.com"),
        "icici" to setOf("icicibank.com"),
        "axisbank" to setOf("axisbank.com"),
        "npci" to setOf("npci.org.in")
    )

    /** Curated baseline of high-confidence official domains providing positive low-risk evidence. */
    private val verifiedOfficialDomains: Set<String> = buildSet {
        brandOfficialDomains.values.forEach { addAll(it) }
        addAll(
            setOf(
                "wikipedia.org",
                "mozilla.org",
                "android.com",
                "github.com",
                "cloudflare.com",
                "stackoverflow.com",
                "linkedin.com",
                "india.gov.in",
                "incometax.gov.in",
                "uidai.gov.in",
                "epfindia.gov.in",
                "rbi.org.in",
                "digilocker.gov.in"
            )
        )
    }

    private val shortBrandNames = setOf("sbi", "rbi", "upi", "pan", "gov", "nic")

    fun analyze(
        rawDomain: String,
        queryType: Int = BrowserMonitorConfig.DNS_TYPE_A,
        nowMillis: Long = System.currentTimeMillis()
    ): DomainAnalysisResult {
        val cleaned = normalizeDomain(rawDomain)
        if (cleaned == null) {
            return DomainAnalysisResult(
                domain = rawDomain.trim(),
                riskLevel = DomainRiskLevel.UNKNOWN,
                reasons = listOf("The domain name is empty or malformed and cannot be reliably analyzed."),
                recommendedAction = "Treat this entry as unverified and do not rely on it for safety.",
                timestampMillis = nowMillis,
                analysisSource = DomainAnalysisSource.LOCAL_RULE_BASED,
                evidenceStrength = EvidenceStrength.INSUFFICIENT,
                queryType = queryType,
                score = 0
            )
        }

        // Check raw IP address host first
        if (isIpAddress(cleaned)) {
            return DomainAnalysisResult(
                domain = cleaned,
                riskLevel = DomainRiskLevel.SUSPICIOUS,
                reasons = listOf(
                    "The host is a raw IP address rather than a registered domain name.",
                    "Legitimate services occasionally use IP hosts, so this alone does not confirm malicious intent."
                ),
                recommendedAction = "Verify why an application or link is connecting to a raw IP address before trusting it.",
                timestampMillis = nowMillis,
                analysisSource = DomainAnalysisSource.LOCAL_RULE_BASED,
                evidenceStrength = EvidenceStrength.MODERATE,
                queryType = queryType,
                score = 35
            )
        }

        val labels = cleaned.split('.')
        if (labels.size < 2 || labels.any { it.isEmpty() || it.length > 63 }) {
            return DomainAnalysisResult(
                domain = cleaned,
                riskLevel = DomainRiskLevel.UNKNOWN,
                reasons = listOf("Insufficient domain structure to perform reliable rule-based classification."),
                recommendedAction = "Verify the destination independently if you did not expect this request.",
                timestampMillis = nowMillis,
                analysisSource = DomainAnalysisSource.LOCAL_RULE_BASED,
                evidenceStrength = EvidenceStrength.INSUFFICIENT,
                queryType = queryType,
                score = 0
            )
        }

        val registrable = registrableDomain(cleaned)
        val tld = labels.last()
        val hasPunycode = labels.any { it.startsWith("xn--", ignoreCase = true) }
        val isOfficialGov = officialGovernmentSuffixes.any { registrable == it || registrable.endsWith(".$it") }
        val isVerifiedOfficial = isOfficialGov ||
            verifiedOfficialDomains.any { cleaned == it || cleaned.endsWith(".$it") }
        val isShortener = knownShortenerDomains.any { cleaned == it || cleaned.endsWith(".$it") }

        val reasons = mutableListOf<String>()
        var score = 0

        // Positive evidence fast-path: only when verified official AND clean structure
        if (isVerifiedOfficial && !hasPunycode && labels.size <= 5 && cleaned.length <= 100) {
            val positiveReason = if (isOfficialGov) {
                "Matches an official government domain suffix ($registrable) with no structural anomalies."
            } else {
                "Matches a known verified official domain ($registrable) with no structural anomalies."
            }
            return DomainAnalysisResult(
                domain = cleaned,
                riskLevel = DomainRiskLevel.SAFE,
                reasons = listOf(
                    positiveReason,
                    "Note: Local rule-based checks cannot verify page content or HTTPS endpoint integrity."
                ),
                recommendedAction = "No action needed. Still stay cautious of unexpected login or payment prompts.",
                timestampMillis = nowMillis,
                analysisSource = DomainAnalysisSource.LOCAL_RULE_BASED,
                evidenceStrength = EvidenceStrength.STRONG,
                queryType = queryType,
                score = 0
            )
        }

        // URL shortener (never automatically HIGH_RISK)
        if (isShortener) {
            score += 30
            reasons.add("Matches a known URL-shortener domain ($registrable), which hides the final destination.")
        }

        // Punycode / IDN homograph indicator
        if (hasPunycode) {
            score += 30
            reasons.add("Contains Punycode encoding (xn--), which can be used to visually mimic legitimate domains.")
        }

        // Brand lookalike & typosquatting detection (outside official domains)
        val matchedBrandSpoof = detectBrandImpersonation(cleaned, labels, registrable)
        if (matchedBrandSpoof != null) {
            score += matchedBrandSpoof.score
            reasons.add(matchedBrandSpoof.reason)
        }

        // Fake government / banking naming patterns outside official domains
        val matchedGovBankTerms = financialAndGovKeywords.filter { term ->
            containsDomainToken(labels, term)
        }
        val matchedAuthTerms = sensitiveAuthKeywords.filter { term ->
            containsDomainToken(labels, term)
        }

        val hasSuspiciousTld = tld in suspiciousTlds
        val hyphenCount = cleaned.count { it == '-' }
        val isExcessiveSubdomains = labels.size >= 5
        val isVeryLongDomain = cleaned.length > 60
        val hasHighDigitRatio = hasUnusualDigits(labels.dropLast(1))

        if (matchedGovBankTerms.isNotEmpty() && !isOfficialGov) {
            val strongContext = hasSuspiciousTld || matchedAuthTerms.isNotEmpty() || hyphenCount >= 2
            if (strongContext) {
                score += 45
                reasons.add(
                    "Combines government or banking terms (${matchedGovBankTerms.joinToString()}) " +
                        "with deceptive naming indicators outside an official domain."
                )
            } else {
                // Single term alone is informational unless paired with stronger indicators
                reasons.add(
                    "Contains banking or government terminology (${matchedGovBankTerms.joinToString()}) " +
                        "outside curated official domains; verify independently."
                )
                score += 10
            }
        }

        if (matchedAuthTerms.isNotEmpty()) {
            when {
                matchedAuthTerms.size >= 2 && (hasSuspiciousTld || hyphenCount >= 2 || isExcessiveSubdomains) -> {
                    score += 35
                    reasons.add(
                        "Combines multiple authentication/urgency keywords (${matchedAuthTerms.take(3).joinToString()}) " +
                            "with unusual domain structure."
                    )
                }
                matchedAuthTerms.size >= 2 -> {
                    score += 20
                    reasons.add(
                        "Contains multiple authentication-related terms (${matchedAuthTerms.take(3).joinToString()}), " +
                            "which warrants extra verification."
                    )
                }
                hasSuspiciousTld || matchedBrandSpoof != null -> {
                    score += 20
                    reasons.add(
                        "Pairs an authentication-related term (${matchedAuthTerms.first()}) with a higher-risk domain indicator."
                    )
                }
                else -> {
                    // Single auth keyword alone does NOT make a domain suspicious or malicious
                    reasons.add(
                        "Contains '${matchedAuthTerms.first()}'. This word is common on legitimate sites and is not a threat by itself."
                    )
                }
            }
        }

        if (hasSuspiciousTld) {
            score += 15
            reasons.add("Uses a top-level domain (.$tld) frequently abused in phishing campaigns.")
        }

        if (isExcessiveSubdomains) {
            score += 25
            reasons.add("Has an unusually deep subdomain chain (${labels.size} labels), sometimes used to obscure the real domain.")
        }

        if (hyphenCount >= 3) {
            score += 15
            reasons.add("Contains an unusual number of hyphens ($hyphenCount) across domain labels.")
        }

        if (isVeryLongDomain) {
            score += 10
            reasons.add("Domain name is unusually long (${cleaned.length} characters).")
        }

        if (hasHighDigitRatio) {
            score += 10
            reasons.add("Contains unusual digit sequences inside domain labels.")
        }

        val clampedScore = score.coerceIn(0, 100)
        val (riskLevel, evidenceStrength, recommendation) = when {
            clampedScore >= 60 -> Triple(
                DomainRiskLevel.HIGH_RISK,
                EvidenceStrength.STRONG,
                "Avoid opening or signing into this domain. Verify the service directly through its official app or typed official website."
            )
            clampedScore >= 25 -> Triple(
                DomainRiskLevel.SUSPICIOUS,
                if (clampedScore >= 40) EvidenceStrength.MODERATE else EvidenceStrength.WEAK,
                "Exercise caution before interacting with this domain. Do not enter passwords, OTPs, or payment details until verified."
            )
            else -> Triple(
                DomainRiskLevel.UNKNOWN,
                EvidenceStrength.INSUFFICIENT,
                "Local rule-based checks found insufficient evidence to classify this domain as safe or risky. Verify unfamiliar sites independently."
            )
        }

        val finalReasons = if (reasons.isEmpty()) {
            listOf(
                "No strong suspicious indicators matched local rules.",
                "Absence of local warnings does not prove a domain is safe; no external reputation feed is integrated."
            )
        } else {
            reasons
        }

        return DomainAnalysisResult(
            domain = cleaned,
            riskLevel = riskLevel,
            reasons = finalReasons,
            recommendedAction = recommendation,
            timestampMillis = nowMillis,
            analysisSource = DomainAnalysisSource.LOCAL_RULE_BASED,
            evidenceStrength = evidenceStrength,
            queryType = queryType,
            score = clampedScore
        )
    }

    private data class BrandSpoofMatch(val reason: String, val score: Int)

    private fun detectBrandImpersonation(
        cleaned: String,
        labels: List<String>,
        registrable: String
    ): BrandSpoofMatch? {
        val nonTldLabels = labels.dropLast(1)
        val registrableMainLabel = registrable.substringBefore('.')

        for ((brand, officialDomains) in brandOfficialDomains) {
            if (officialDomains.any { cleaned == it || cleaned.endsWith(".$it") }) {
                continue
            }

            // 1. Substring / hyphen / leetspeak match inside any label outside official domain
            val normalizedMatches = nonTldLabels.any { rawLabel ->
                val deLeeted = normalizeLookalikeChars(rawLabel)
                if (brand in shortBrandNames) {
                    // For short brands (sbi, rbi, etc.), require exact token match to avoid false positives like "usbinfo"
                    rawLabel.split('-', '_').any { normalizeLookalikeChars(it) == brand }
                } else {
                    deLeeted.contains(brand)
                }
            }
            if (normalizedMatches) {
                val hasDeceptiveStructure = nonTldLabels.size >= 2 ||
                    cleaned.contains('-') ||
                    nonTldLabels.any { it != normalizeLookalikeChars(it) }
                return BrandSpoofMatch(
                    reason = "Appears to reference or mimic the '$brand' brand outside its official domain (${officialDomains.first()}).",
                    score = if (hasDeceptiveStructure) 55 else 40
                )
            }

            // 2. Single-character typosquatting check on main registrable label (for brands >= 5 chars)
            if (brand.length >= 5) {
                val normalizedMain = normalizeLookalikeChars(registrableMainLabel)
                if (normalizedMain != brand && abs(normalizedMain.length - brand.length) <= 1) {
                    if (isEditDistanceOne(normalizedMain, brand)) {
                        return BrandSpoofMatch(
                            reason = "Closely resembles the '$brand' brand name (possible typosquatting) outside its official domain.",
                            score = 55
                        )
                    }
                }
            }
        }
        return null
    }

    private fun normalizeLookalikeChars(label: String): String =
        label.lowercase(Locale.ROOT)
            .replace("rn", "m")
            .replace("vv", "w")
            .replace('0', 'o')
            .replace('1', 'l')
            .replace('3', 'e')
            .replace('4', 'a')
            .replace('5', 's')
            .replace('7', 't')
            .replace("-", "")
            .replace("_", "")

    private fun isEditDistanceOne(a: String, b: String): Boolean {
        if (a == b) return false
        val lenDiff = abs(a.length - b.length)
        if (lenDiff > 1) return false

        var i = 0
        var j = 0
        var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) {
                i++
                j++
            } else {
                // Allow single adjacent transposition (e.g. "goolge" vs "google")
                if (edits == 0 && i + 1 < a.length && j + 1 < b.length &&
                    a[i] == b[j + 1] && a[i + 1] == b[j]
                ) {
                    edits++
                    i += 2
                    j += 2
                    continue
                }
                edits++
                if (edits > 1) return false
                when {
                    a.length > b.length -> i++
                    b.length > a.length -> j++
                    else -> {
                        i++
                        j++
                    }
                }
            }
        }
        if (i < a.length || j < b.length) edits++
        return edits == 1
    }

    private fun containsDomainToken(labels: List<String>, keyword: String): Boolean {
        val normalizedKeyword = keyword.lowercase(Locale.ROOT)
        return labels.dropLast(1).any { label ->
            val lower = label.lowercase(Locale.ROOT)
            if (lower == normalizedKeyword || lower.contains(normalizedKeyword) && normalizedKeyword.length >= 5) {
                true
            } else {
                lower.split('-', '_').any { it == normalizedKeyword }
            }
        }
    }

    private fun hasUnusualDigits(labels: List<String>): Boolean =
        labels.any { label ->
            val digits = label.count(Char::isDigit)
            val letters = label.count(Char::isLetter)
            digits >= 4 && letters >= 2
        }

    private fun normalizeDomain(rawDomain: String): String? {
        val trimmed = rawDomain.trim().trimEnd('.')
        if (trimmed.isEmpty()) return null
        if (trimmed.contains("://") || trimmed.contains('/') || trimmed.contains(' ') || trimmed.contains('?')) {
            return null
        }
        val unwrapped = trimmed.removeSurrounding("[", "]")
        if (isIpAddress(unwrapped)) return unwrapped.lowercase(Locale.ROOT)
        if (unwrapped.length > 253) return null
        return try {
            IDN.toASCII(unwrapped, IDN.ALLOW_UNASSIGNED).lowercase(Locale.ROOT)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun registrableDomain(hostname: String): String {
        val labels = hostname.split('.')
        if (labels.size < 2) return hostname
        val suffix = labels.takeLast(2).joinToString(".")
        val count = if (suffix in compoundPublicSuffixes) 3 else 2
        return labels.takeLast(count.coerceAtMost(labels.size)).joinToString(".")
    }

    fun isIpAddress(hostname: String): Boolean {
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
