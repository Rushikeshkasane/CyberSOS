import re
from urllib.parse import parse_qsl, urlsplit

from .url_checks import inspect_url


MAX_RISK_SCORE = 100
RISK_THRESHOLDS = {
    "LOW": (0, 19),
    "MEDIUM": (20, 49),
    "HIGH": (50, 100),
}
SUPPORTED_TYPES = frozenset({"URL", "UPI", "TEXT", "OTHER"})
UPI_PAYEE = re.compile(r"[A-Za-z0-9._-]{2,256}@[A-Za-z][A-Za-z0-9.-]{1,63}\Z")
URL_IN_TEXT = re.compile(r"(?i)(?:https?://|www\.)[^\s<>\"']+")
UNSAFE_URI_IN_TEXT = re.compile(
    r"(?i)\b(?:javascript|data|file|intent):[^\s<>\"']+"
)
PAYMENT_TERMS = re.compile(
    r"(?i)\b(?:pay|payment|transfer|send money|upi|भुगतान|पैसे भेज|"
    r"पेमेंट|पैसे पाठवा)\b"
)
CREDENTIAL_TERMS = re.compile(
    r"(?i)\b(?:otp|one[- ]time password|password|passcode|pin|cvv|"
    r"पासवर्ड|ओटीपी|पिन)\b"
)
URGENCY_TERMS = re.compile(
    r"(?i)\b(?:urgent|immediately|act now|today only|account blocked|"
    r"verify now|तुरंत|लगेच|तात्काळ|खाते बंद)\b"
)
IMPERSONATION_TERMS = re.compile(
    r"(?i)\b(?:bank|support|police|government|official|customer care|"
    r"बँक|सरकार|पोलिस|अधिकारी)\b"
)
UPI_ALLOWED_PARAMETERS = frozenset(
    {
        "pa", "pn", "mc", "tid", "tr", "tn", "am", "cu", "url",
        "mode", "orgid", "sign", "ver", "purpose",
    }
)
UPI_SUSPICIOUS_NOTE_TERMS = re.compile(
    r"(?i)(?:otp|password|passcode|pin|cvv|urgent|immediately|"
    r"pay now|send money|transfer now|claim|refund|reward|verify now|"
    r"ओटीपी|पासवर्ड|तुरंत|लगेच|पैसे पाठवा)"
)
PAYMENT_SCHEMES = frozenset(
    {"bitcoin", "ethereum", "lightning", "payto", "upi"}
)
SAFE_URI_SCHEMES = frozenset({"geo", "mailto", "sms", "tel"})
SUSPICIOUS_URI_SCHEMES = frozenset({"data", "file", "intent", "javascript"})
SUPPORTED_OTHER_PREFIXES = (
    "begin:vcard",
    "mecard:",
    "matmsg:",
    "smsto:",
)
WIFI_AUTH_FIELD = re.compile(
    r"(?:^|;)T:(?:WPA|WEP|NOPASS|SAE|WPA2-EAP)(?:;|$)",
    re.IGNORECASE,
)
WIFI_SSID_FIELD = re.compile(r"(?:^|;)S:(?:\\.|[^;])+(?:;|$)", re.IGNORECASE)
def _finding(code, severity, points, description):
    return {
        "code": code,
        "severity": severity,
        "points": points,
        "description": description,
    }


def _is_ip_host(hostname):
    from ipaddress import ip_address

    try:
        ip_address(hostname.rstrip("."))
        return True
    except ValueError:
        return False


def _is_url(payload):
    try:
        parsed = urlsplit(payload)
        if parsed.scheme.lower() in {"http", "https"}:
            return True
        if parsed.scheme:
            return False
        if any(character.isspace() for character in payload):
            return False
        candidate = payload[2:] if payload.startswith("//") else payload
        host = urlsplit("//" + candidate).hostname
        return bool(host and ("." in host or _is_ip_host(host)))
    except ValueError:
        return "://" in payload


def _is_upi(payload):
    try:
        parsed = urlsplit(payload)
    except ValueError:
        return payload.casefold().startswith("upi:")
    return parsed.scheme.casefold() == "upi"


def _is_supported_wifi(payload):
    if not payload.casefold().startswith("wifi:"):
        return False
    fields = payload[5:]
    return bool(
        fields.endswith(";;")
        and WIFI_AUTH_FIELD.search(fields)
        and WIFI_SSID_FIELD.search(fields)
    )


def _infer_payload_type(payload):
    if _is_upi(payload):
        return "UPI"
    if _is_url(payload):
        return "URL"
    if (
        payload.casefold().startswith(SUPPORTED_OTHER_PREFIXES)
        or _is_supported_wifi(payload)
    ):
        return "OTHER"
    if any(
        character in payload
        for character in ("\x00", "\ufffd")
    ) or any(
        ord(character) < 32 and character not in "\t\n\r"
        for character in payload
    ):
        return "OTHER"
    try:
        scheme = urlsplit(payload).scheme.casefold()
    except ValueError:
        scheme = ""
    if scheme:
        return "OTHER"
    return "TEXT"


def _analyze_upi(payload):
    findings = []
    try:
        parsed = urlsplit(payload)
        pairs = parse_qsl(
            parsed.query,
            keep_blank_values=True,
            max_num_fields=100,
            strict_parsing=False,
        )
    except ValueError:
        return [
            _finding(
                "UPI_URI_MALFORMED",
                "HIGH",
                40,
                "The UPI URI could not be parsed safely.",
            )
        ]

    if parsed.scheme.casefold() != "upi" or parsed.netloc.casefold() != "pay":
        findings.append(
            _finding(
                "UPI_URI_STRUCTURE_INVALID",
                "HIGH",
                35,
                "Expected a UPI payment URI with the upi://pay structure.",
            )
        )

    raw_query_parts = parsed.query.split("&") if parsed.query else []
    if any(not part or "=" not in part for part in raw_query_parts):
        findings.append(
            _finding(
                "UPI_PARAMETER_MALFORMED",
                "MEDIUM",
                15,
                "At least one UPI query parameter is missing a name or value "
                "separator.",
            )
        )
    if re.search(r"%(?![0-9a-fA-F]{2})", parsed.query):
        findings.append(
            _finding(
                "UPI_PARAMETER_ENCODING_INVALID",
                "MEDIUM",
                15,
                "The UPI query contains a malformed percent-encoding escape.",
            )
        )

    values = {}
    duplicate_keys = set()
    for key, value in pairs:
        normalized_key = key.casefold()
        if normalized_key in values:
            duplicate_keys.add(normalized_key)
        values[normalized_key] = value
    if duplicate_keys:
        findings.append(
            _finding(
                "UPI_DUPLICATE_PARAMETER",
                "MEDIUM",
                15,
                "The UPI URI contains duplicate parameter names.",
            )
        )

    payee = values.get("pa", "")
    if not payee or not UPI_PAYEE.fullmatch(payee):
        findings.append(
            _finding(
                "UPI_PAYEE_ADDRESS_INVALID",
                "HIGH",
                35,
                "The payee address is missing or does not match the "
                "expected local-part@handle structure.",
            )
        )

    unknown_parameters = sorted(set(values) - UPI_ALLOWED_PARAMETERS)
    if unknown_parameters:
        findings.append(
            _finding(
                "UPI_UNKNOWN_PARAMETER",
                "MEDIUM",
                10,
                "The UPI URI contains unrecognized parameter names.",
            )
        )
    if UPI_SUSPICIOUS_NOTE_TERMS.search(values.get("tn", "")):
        findings.append(
            _finding(
                "UPI_SUSPICIOUS_PAYMENT_NOTE",
                "MEDIUM",
                20,
                "The payment note contains credential or urgency language.",
            )
        )
    amount = values.get("am")
    if amount and not re.fullmatch(r"\d{1,10}(?:\.\d{1,2})?", amount):
        findings.append(
            _finding(
                "UPI_AMOUNT_MALFORMED",
                "MEDIUM",
                15,
                "The UPI amount is not in a recognized numeric format.",
            )
        )
    if values.get("cu", "").upper() not in {"", "INR"}:
        findings.append(
            _finding(
                "UPI_CURRENCY_UNUSUAL",
                "MEDIUM",
                15,
                "The UPI currency is not INR.",
            )
        )
    if values.get("url"):
        findings.append(
            _finding(
                "UPI_EXTERNAL_URL_PRESENT",
                "MEDIUM",
                20,
                "The UPI URI includes an external URL parameter; it was not "
                "opened or contacted.",
            )
        )
    return findings


def _analyze_text(payload):
    findings = []
    payment = bool(PAYMENT_TERMS.search(payload))
    credentials = bool(CREDENTIAL_TERMS.search(payload))
    urgency = bool(URGENCY_TERMS.search(payload))
    impersonation = bool(IMPERSONATION_TERMS.search(payload))

    if payment:
        findings.append(
            _finding(
                "PAYMENT_REQUEST_LANGUAGE",
                "MEDIUM",
                15,
                "The text contains payment or money-transfer language.",
            )
        )
    if credentials:
        findings.append(
            _finding(
                "CREDENTIAL_REQUEST_LANGUAGE",
                "HIGH",
                35,
                "The text mentions credentials or authentication secrets.",
            )
        )
    if urgency:
        findings.append(
            _finding(
                "URGENCY_LANGUAGE",
                "MEDIUM",
                15,
                "The text contains urgency or account-threat language.",
            )
        )
    if impersonation and (urgency or credentials or payment):
        findings.append(
            _finding(
                "POSSIBLE_IMPERSONATION_LANGUAGE",
                "MEDIUM",
                15,
                "Authority or support language appears with a sensitive "
                "request; impersonation is not confirmed.",
            )
        )

    urls = URL_IN_TEXT.findall(payload) + UNSAFE_URI_IN_TEXT.findall(payload)
    if urls:
        findings.append(
            _finding(
                "URL_EMBEDDED_IN_TEXT",
                "MEDIUM",
                10,
                "The text contains a URL; it was not opened.",
            )
        )
        for url in urls[:5]:
            findings.extend(inspect_url(url.rstrip(".,);]")))
    return findings


def _risk_level(score):
    if score >= 50:
        return "HIGH"
    if score >= 20:
        return "MEDIUM"
    return "LOW"


def _recommended_action(payload_type, risk_level):
    if risk_level == "HIGH":
        return "Do not act on this content. Verify independently using a trusted channel."
    if payload_type == "UPI":
        return (
            "Verify the payee and amount in your payment app before any "
            "manual payment. This API never initiates payments."
        )
    if payload_type == "URL":
        return "Review the destination independently; do not rely on this heuristic assessment."
    if risk_level == "MEDIUM":
        return "Verify the request independently before sharing information or sending money."
    return "No strong indicator was found. This does not guarantee the content is safe."


def analyze_payload(payload, client_payload_type):
    actual_type = _infer_payload_type(payload)
    findings = []
    if client_payload_type != actual_type:
        findings.append(
            _finding(
                "CLIENT_PAYLOAD_TYPE_MISMATCH",
                "LOW",
                5,
                "The supplied payload_type did not match the payload structure; "
                "the server used its own classification.",
            )
        )

    if actual_type == "URL":
        findings.extend(inspect_url(payload))
    elif actual_type == "UPI":
        findings.extend(_analyze_upi(payload))
    elif actual_type == "TEXT":
        findings.extend(_analyze_text(payload))
    else:
        try:
            scheme = urlsplit(payload).scheme.casefold()
        except ValueError:
            scheme = ""
        if _is_supported_wifi(payload):
            findings.append(
                _finding(
                    "WIFI_CONFIGURATION_DETECTED",
                    "LOW",
                    0,
                    "The payload contains Wi-Fi setup data. It was not used "
                    "to join a network.",
                )
            )
        elif payload.casefold().startswith(SUPPORTED_OTHER_PREFIXES):
            findings.append(
                _finding(
                    "SUPPORTED_QR_FORMAT",
                    "LOW",
                    0,
                    "The payload matches a recognized contact or messaging "
                    "QR format. It was not opened or acted on.",
                )
            )
        elif scheme in PAYMENT_SCHEMES:
            findings.append(
                _finding(
                    "PAYMENT_URI_DETECTED",
                    "LOW",
                    0,
                    "The payload resembles a payment URI. Recipient and "
                    "amount were not verified and no payment was initiated.",
                )
            )
        elif scheme in SAFE_URI_SCHEMES:
            findings.append(
                _finding(
                    "SUPPORTED_URI_FORMAT",
                    "LOW",
                    0,
                    "The payload uses a recognized contact or location URI "
                    "scheme. It was not opened.",
                )
            )
        elif scheme in SUSPICIOUS_URI_SCHEMES:
            findings.append(
                _finding(
                    "SUSPICIOUS_URI_SCHEME",
                    "HIGH",
                    50,
                    "The payload uses a scheme that may execute content or "
                    "invoke a privileged handler. It was not opened or "
                    "executed.",
                )
            )
        elif scheme:
            findings.append(
                _finding(
                    "UNRECOGNIZED_URI_SCHEME",
                    "MEDIUM",
                    20,
                    "The URI scheme is not in the supported-format list. "
                    "It was not opened or executed.",
                )
            )

    score = min(
        MAX_RISK_SCORE,
        sum(finding["points"] for finding in findings),
    )
    public_findings = [
        {
            "code": finding["code"],
            "severity": finding["severity"],
            "description": finding["description"],
        }
        for finding in findings
    ]
    risk_level = _risk_level(score)
    if findings:
        explanation = (
            "The listed heuristic indicators contributed to this risk score. "
            "They are not proof of fraud."
        )
    else:
        explanation = (
            "No configured heuristic indicator was found. This is not a "
            "guarantee that the content is safe."
        )

    return {
        "success": True,
        "payload_type": actual_type,
        "risk_level": risk_level,
        "risk_score": score,
        "findings": public_findings,
        "explanation": explanation,
        "recommended_action": _recommended_action(actual_type, risk_level),
        "fraud_verdict": "not_assessed",
        "safety": {
            "url_opened": False,
            "payment_initiated": False,
            "payload_executed": False,
        },
    }
