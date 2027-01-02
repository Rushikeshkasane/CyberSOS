from ipaddress import ip_address
import re
import unicodedata
from urllib.parse import parse_qsl, urlsplit


MAX_QUERY_FIELDS = 100
KNOWN_SHORTENERS = frozenset(
    {
        "bit.ly",
        "buff.ly",
        "cutt.ly",
        "is.gd",
        "ow.ly",
        "rebrand.ly",
        "t.co",
        "tiny.cc",
        "tinyurl.com",
    }
)
REDIRECT_PARAMETERS = frozenset(
    {
        "continue",
        "dest",
        "destination",
        "forward",
        "go",
        "next",
        "redirect",
        "redirect_url",
        "return",
        "returnto",
        "target",
        "url",
    }
)
HOST_LABEL = re.compile(r"[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?\Z")
BAD_PERCENT_ESCAPE = re.compile(r"%(?![0-9a-fA-F]{2})")
ENCODED_DELIMITER = re.compile(r"%(?:2f|5c|40|3a)", re.IGNORECASE)
DOUBLE_ENCODED_DELIMITER = re.compile(
    r"%25(?:2f|5c|40|3a)", re.IGNORECASE
)
CONFUSABLES = frozenset(
    {
        "\u0430", "\u0432", "\u0435", "\u043a", "\u043c", "\u043d",
        "\u043e", "\u0440", "\u0441", "\u0442", "\u0445", "\u0456",
        "\u03b1", "\u03bf", "\u03c1", "\u03b9",
    }
)


def _finding(code, severity, points, description):
    return {
        "code": code,
        "severity": severity,
        "points": points,
        "description": description,
    }


def _parse_url(payload):
    parsed = urlsplit(payload)
    if parsed.scheme:
        return parsed
    if any(character.isspace() for character in payload):
        return parsed
    candidate = payload[2:] if payload.startswith("//") else payload
    try:
        hostname = urlsplit("//" + candidate).hostname
    except ValueError:
        return parsed
    if hostname and ("." in hostname or _is_ip(hostname)):
        return urlsplit("//" + candidate)
    return parsed


def _is_ip(hostname):
    try:
        ip_address(hostname.rstrip("."))
        return True
    except ValueError:
        return False


def _hostname_details(hostname):
    if not hostname:
        return None, False, []
    hostname = hostname.rstrip(".")
    if _is_ip(hostname):
        return hostname.lower(), True, []

    try:
        ascii_hostname = hostname.encode("idna").decode("ascii").lower()
    except UnicodeError:
        return None, False, []

    labels = ascii_hostname.split(".")
    valid = (
        len(ascii_hostname) <= 253
        and len(labels) >= 2
        and all(
            label
            and len(label) <= 63
            and HOST_LABEL.fullmatch(label)
            for label in labels
        )
    )
    indicators = []
    if any(label.startswith("xn--") for label in labels):
        indicators.append("punycode")

    scripts = set()
    for character in hostname:
        if character.isalpha():
            name = unicodedata.name(character, "")
            for script in ("LATIN", "CYRILLIC", "GREEK"):
                if script in name:
                    scripts.add(script)
                    break
    if "LATIN" in scripts and len(scripts) > 1:
        indicators.append("mixed_script")
    if any(character in CONFUSABLES for character in hostname):
        indicators.append("confusable_character")
    return ascii_hostname, valid, indicators


def inspect_url(payload):
    findings = []
    try:
        parsed = _parse_url(payload)
        hostname = parsed.hostname
        port = parsed.port
    except ValueError:
        parsed = urlsplit("")
        hostname = None
        port = None
        findings.append(
            _finding(
                "MALFORMED_URL",
                "HIGH",
                40,
                "The URL has malformed authority or port syntax.",
            )
        )

    scheme = parsed.scheme.lower()
    if scheme not in {"http", "https"}:
        findings.append(
            _finding(
                "SUSPICIOUS_URL_SCHEME",
                "HIGH",
                40,
                "The URL does not use HTTP or HTTPS.",
            )
        )
    elif scheme == "http":
        findings.append(
            _finding(
                "HTTPS_UNAVAILABLE",
                "MEDIUM",
                15,
                "The URL uses HTTP rather than HTTPS.",
            )
        )

    ascii_hostname, hostname_valid, lookalike = _hostname_details(hostname)
    if not hostname:
        findings.append(
            _finding(
                "HOSTNAME_MISSING",
                "HIGH",
                40,
                "The URL does not contain a usable hostname.",
            )
        )
    elif not hostname_valid:
        findings.append(
            _finding(
                "HOSTNAME_STRUCTURE_INVALID",
                "HIGH",
                35,
                "The hostname has an invalid or unusual structure.",
            )
        )

    if parsed.username is not None or parsed.password is not None:
        findings.append(
            _finding(
                "URL_USERINFO",
                "HIGH",
                30,
                "The URL contains user information before its hostname.",
            )
        )
    if hostname and _is_ip(hostname):
        findings.append(
            _finding(
                "IP_BASED_URL",
                "HIGH",
                50,
                "URL uses an IP address instead of a normal domain.",
            )
        )

    shortener = None
    if ascii_hostname:
        shortener = next(
            (
                domain
                for domain in sorted(KNOWN_SHORTENERS)
                if ascii_hostname == domain
                or ascii_hostname.endswith("." + domain)
            ),
            None,
        )
    if shortener:
        findings.append(
            _finding(
                "KNOWN_URL_SHORTENER",
                "MEDIUM",
                20,
                "The hostname matches a known URL shortener; its destination "
                "was not resolved.",
            )
        )

    for indicator in lookalike:
        findings.append(
            _finding(
                "LOOKALIKE_DOMAIN_INDICATOR",
                "MEDIUM",
                20,
                "The hostname contains an internationalized or mixed-script "
                "lookalike indicator; impersonation is not confirmed.",
            )
        )

    encoding_indicators = []
    if BAD_PERCENT_ESCAPE.search(payload):
        encoding_indicators.append("malformed_percent_escape")
    if ENCODED_DELIMITER.search(payload):
        encoding_indicators.append("encoded_delimiter")
    if DOUBLE_ENCODED_DELIMITER.search(payload):
        encoding_indicators.append("double_encoded_delimiter")
    if encoding_indicators:
        findings.append(
            _finding(
                "SUSPICIOUS_URL_ENCODING",
                "MEDIUM",
                15,
                "The URL contains malformed or encoded structural "
                "delimiters; no alternate destination was opened.",
            )
        )

    redirect_parameters = []
    try:
        pairs = parse_qsl(
            parsed.query,
            keep_blank_values=True,
            max_num_fields=MAX_QUERY_FIELDS,
        )
        redirect_parameters = sorted(
            {
                key.strip().lower()
                for key, _value in pairs
                if key.strip().lower() in REDIRECT_PARAMETERS
            }
        )
    except ValueError:
        findings.append(
            _finding(
                "URL_QUERY_TOO_COMPLEX",
                "MEDIUM",
                10,
                "The query has too many parameters to inspect.",
            )
        )
    if redirect_parameters:
        findings.append(
            _finding(
                "REDIRECT_LIKE_PARAMETER",
                "MEDIUM",
                15,
                "The URL contains parameter names often used for redirects; "
                "no redirect was followed.",
            )
        )

    if port is not None and port not in (
        {80} if scheme == "http" else {443} if scheme == "https" else set()
    ):
        findings.append(
            _finding(
                "NONSTANDARD_PORT",
                "LOW",
                5,
                "The URL specifies a nonstandard port.",
            )
        )

    return findings
