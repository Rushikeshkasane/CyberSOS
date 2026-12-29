"""Rule-based baseline API for CyberSOS message analysis.

This is a transparent heuristic baseline, not a trained machine-learning model.
"""

import re
from typing import Any

from flask import Flask, jsonify, request

app = Flask(__name__)

MAX_MESSAGE_LENGTH = 10_000

_CREDENTIALS = (
    r"(?:\botp\b|one[\s-]?time\s+password|upi\s+pin|"
    r"\bpin\b|\bpassword\b|\bpasscode\b|cvv|ओटीपी|ओटिपी|"
    r"यूपीआई\s*पिन|पिन|पासवर्ड)"
)
_CREDENTIAL_ACTIONS = (
    r"(?:share|send|tell|give|provide|enter|submit|confirm|verify|disclose|"
    r"बताएं|बताइए|भेजें|दें|डालें|साझा\s*करें|शेयर\s*करें|"
    r"सांगा|सांग|द्या|पाठवा|टाका|शेअर\s*करा|"
    r"sanga|sangaa|sang|dya|pathva|taka|share\s+kara|send\s+kara)"
)
_SAFE_WARNING = re.compile(
    rf"(?:\b(?:never|don't|do\s+not|should\s+not|must\s+not|avoid)\b)"
    rf"\s+(?:ever\s+)?{_CREDENTIAL_ACTIONS}\b[^.!?;\n]{{0,60}}{_CREDENTIALS}"
    rf"|(?:कधीही|कधीच|कभी\s+भी|कभी)\s*[^.!?;\n]{{0,30}}"
    rf"(?:शेअर\s+करू\s+नका|शेयर\s+न\s+करें|सांगू\s+नका)[^.!?;\n]{{0,30}}"
    rf"(?:ओटीपी|ओटिपी|पिन|पासवर्ड)",
    re.IGNORECASE,
)
_CREDENTIAL_REQUEST = re.compile(
    rf"(?:{_CREDENTIAL_ACTIONS}).{{0,40}}{_CREDENTIALS}"
    rf"|{_CREDENTIALS}.{{0,40}}(?:{_CREDENTIAL_ACTIONS})",
    re.IGNORECASE,
)
_ACCOUNT_THREAT = re.compile(
    r"(?:account|खाते|खाता).{0,45}"
    r"(?:block(?:ed)?|suspend(?:ed)?|close(?:d)?|disable(?:d)?|"
    r"बंद|निलंबित|ब्लॉक|होईल\s*बंद)"
    r"|(?:block(?:ed)?|suspend(?:ed)?|close(?:d)?|disable(?:d)?|"
    r"बंद|निलंबित|ब्लॉक).{0,45}(?:account|खाते|खाता)",
    re.IGNORECASE,
)
_PRIZE_CLAIM = re.compile(
    r"\b(?:won|winner|prize|gift\s+card|lottery|jackpot|claim\s+your\s+reward)\b"
    r"|(?:जीत|जीते|इनाम|बक्षीस|लॉटरी|बक्षीस\s+जिंका)",
    re.IGNORECASE,
)
_JOB_BAIT = re.compile(
    r"\b(?:guaranteed\s+job|job\s+is\s+confirmed|job\s+offer)\b"
    r"|(?:नौकरी|नोकरी).{0,30}(?:पक्की|निश्चित|गारंटी)"
    r"|(?:job|naukri|nokri).{0,30}(?:pakki|guaranteed|confirm)",
    re.IGNORECASE,
)
_PAYMENT_ASK = re.compile(
    r"\b(?:pay|send|deposit|transfer|submit|charge|fee|payment)\b"
    r"|(?:भुगतान|जमा\s+करें|जमा\s+करा|भरा|भरें|भरावे|पैसे\s+भेजें)"
    r"|(?:paise\s+bharo|rakam\s+bharo|deposit\s+kara)",
    re.IGNORECASE,
)
_AMOUNT = re.compile(r"(?:₹|rs\.?\s*)\s*\d+|\b\d+\s*(?:rupees?|रुपये|रु\.?)", re.I)
_PAYMENT_CONTEXT = re.compile(
    r"\b(?:to\s+(?:claim|receive|get|unlock)|first|before\s+(?:joining|getting))\b"
    r"|(?:दावा|पाने|मिळवण्यासाठी|आधी|पहले|पाने\s+के\s+लिए)"
    r"|(?:claim|receive|get).{0,30}(?:prize|job|reward|offer)",
    re.IGNORECASE,
)
_URGENCY = re.compile(
    r"\b(?:now|immediately|urgent|today|within\s+\d+\s+hours?)\b"
    r"|(?:लगेच|तुरंत|तत्काल|आत्ताच|अभी|आज\s+ही)"
    r"|(?:lagech|aatach|turant|abhi)",
    re.IGNORECASE,
)
_SHORTENER = re.compile(r"\b(?:bit\.ly|tinyurl\.com|t\.co|goo\.gl|cutt\.ly|rb\.gy)/\S+", re.I)
_LINK_ACTION = re.compile(
    r"\b(?:click|open|visit|verify|update|confirm)\b.{0,50}https?://\S+"
    r"|https?://\S+.{0,50}\b(?:click|open|verify|update|confirm)\b",
    re.IGNORECASE,
)


def _has(pattern: re.Pattern[str], text: str) -> bool:
    return pattern.search(text) is not None


def analyze_message(text: str) -> dict[str, Any]:
    """Assess common scam signals without claiming certainty."""
    text_without_safe_warnings = _SAFE_WARNING.sub(" ", text)
    credential_request = _has(_CREDENTIAL_REQUEST, text_without_safe_warnings)
    account_threat = _has(_ACCOUNT_THREAT, text)
    prize_claim = _has(_PRIZE_CLAIM, text)
    job_bait = _has(_JOB_BAIT, text)
    payment_demand = _has(_PAYMENT_ASK, text) and (
        _has(_AMOUNT, text) or _has(_PAYMENT_CONTEXT, text)
    )
    suspicious_link = _has(_SHORTENER, text) or _has(_LINK_ACTION, text)
    urgency = _has(_URGENCY, text)

    reasons: list[str] = []
    score = 0
    if credential_request:
        reasons.append("It asks you to share or enter a sensitive OTP, PIN, or password.")
        score += 5
    if account_threat:
        reasons.append("It threatens to block, suspend, or close an account.")
        score += 3
    if payment_demand:
        reasons.append("It requests an advance payment or deposit.")
        score += 4
    if prize_claim:
        reasons.append("It uses a prize or reward claim that should be verified independently.")
        score += 3
    if job_bait:
        reasons.append("It makes a job or income promise that may be used to pressure you.")
        score += 2
    if suspicious_link:
        reasons.append("It includes a link or asks you to use a link; verify the destination independently.")
        score += 3
    if urgency and (credential_request or account_threat or payment_demand or suspicious_link):
        reasons.append("It pressures you to act quickly.")
        score += 1

    paired_high_risk_signals = (
        (credential_request and account_threat)
        or (payment_demand and (prize_claim or job_bait))
    )
    if paired_high_risk_signals or score >= 5:
        risk_level = "HIGH"
        assessment = (
            "This message combines strong scam warning signs. Do not share credentials "
            "or send money based on this message."
        )
        recommended_action = (
            "Do not reply, open its links, or pay. Contact the organization using its "
            "official app, website, or a verified phone number. If you shared an OTP "
            "or PIN, contact your bank immediately."
        )
    elif score >= 3:
        risk_level = "MEDIUM"
        assessment = (
            "This message contains warning signs. Verify it independently before "
            "clicking, replying, or making a payment."
        )
        recommended_action = (
            "Pause and check through the organization's official app, website, or "
            "verified phone number. Do not use contact details or links in the message."
        )
    else:
        risk_level = "LOW"
        assessment = (
            "Few common scam warning signs were detected. This is not a guarantee "
            "that the message is safe."
        )
        recommended_action = (
            "Continue to be cautious. Never share an OTP, UPI PIN, or password, and "
            "verify unexpected requests through an official channel."
        )
        reasons.append("No strong scam indicators were found by this rule-based check.")

    return {
        "status": "rule_based_baseline",
        "risk_level": risk_level,
        "message": assessment,
        "reasons": reasons,
        "recommended_action": recommended_action,
        "received_text": text,
    }


@app.post("/analyze")
def analyze() -> tuple[Any, int] | Any:
    payload = request.get_json(silent=True)
    if not isinstance(payload, dict):
        return jsonify({"status": "error", "error": "Request body must be a JSON object."}), 400

    message = payload.get("message")
    if not isinstance(message, str):
        return jsonify({"status": "error", "error": "The 'message' field must be a string."}), 400

    message = message.strip()
    if not message:
        return jsonify({"status": "error", "error": "Message cannot be empty."}), 400
    if len(message) > MAX_MESSAGE_LENGTH:
        return (
            jsonify(
                {
                    "status": "error",
                    "error": "Message exceeds the 10000 character limit.",
                }
            ),
            400,
        )

    return jsonify(analyze_message(message))


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=5000, debug=False)
