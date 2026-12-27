import re
from pathlib import Path
from typing import Any

from flask import Flask, jsonify, request

app = Flask(__name__)

MODEL_PATH = (
    Path(__file__).resolve().parent.parent
    / "ml"
    / "models"
    / "sms_spam_model.joblib"
)

_FALLBACK_RULES = (
    ("requests sensitive credentials", r"\b(?:otp|one[- ]time password|password|pin|cvv)\b"),
    ("uses urgent or account-threat language", r"\b(?:urgent|immediately|act now|suspended|blocked|verify now)\b"),
    ("contains a web link", r"(?:https?://|www\.)"),
    ("promises a prize or reward", r"\b(?:prize|winner|claim|reward|cash|gift card)\b"),
    ("requests a money transfer or fee", r"\b(?:send money|wire transfer|pay a fee|bank transfer)\b"),
)


def _load_model() -> Any:
    if not MODEL_PATH.is_file():
        raise FileNotFoundError(f"Trained model not found: {MODEL_PATH}")

    import joblib

    model = joblib.load(MODEL_PATH)
    if not callable(getattr(model, "predict", None)):
        raise TypeError("Saved model does not provide predict().")
    if not callable(getattr(model, "predict_proba", None)):
        raise TypeError("Saved model does not provide predict_proba().")

    classes = getattr(model, "classes_", None)
    if classes is None or {int(value) for value in classes} != {0, 1}:
        raise TypeError("Saved model must be fitted for ham=0 and spam=1.")
    return model


try:
    app.extensions["sms_model"] = _load_model()
    app.logger.info("Loaded SMS classifier from %s", MODEL_PATH)
except Exception:
    app.extensions["sms_model"] = None
    app.logger.exception("SMS classifier could not be loaded from %s", MODEL_PATH)


def _ml_assessment(model: Any, message: str) -> dict[str, Any]:
    classes = [int(value) for value in model.classes_]
    predicted_label = int(model.predict([message])[0])
    if predicted_label not in (0, 1):
        raise ValueError(f"Unexpected model label: {predicted_label}")

    probabilities = model.predict_proba([message])[0]
    if len(probabilities) != len(classes):
        raise ValueError("Model probability output does not match its classes.")

    confidence = float(probabilities[classes.index(predicted_label)])
    if not 0.0 <= confidence <= 1.0:
        raise ValueError("Model returned an invalid probability.")

    is_spam = predicted_label == 1
    indicators = _matched_rule_indicators(message)
    if (is_spam and confidence >= 0.75) or len(indicators) >= 2:
        risk_level = "HIGH"
    elif not is_spam and confidence >= 0.75 and not indicators:
        risk_level = "LOW"
    else:
        risk_level = "MEDIUM"

    label = "spam" if is_spam else "ham"
    source = "hybrid" if indicators else "ml"
    analysis_status = (
        "ML prediction with rule indicators"
        if indicators
        else "ML prediction (experimental)"
    )
    message_summary = (
        f"The SMS model predicted {label} with {confidence:.1%} "
        "estimated model confidence."
    )
    if indicators:
        message_summary += " Additional rule-based warning indicators were found."
    message_summary += " This is not a guarantee of safety."

    return {
        "status": "success",
        "analysis_status": analysis_status,
        "analysis_source": source,
        "message": message_summary,
        "risk_level": risk_level,
        "reasons": [
            f"SMS spam model prediction: {label} (class {predicted_label}).",
            f"Estimated model confidence: {confidence:.1%}; this value is not a calibrated safety probability.",
            *indicators,
        ],
        "recommended_action": _recommended_action(risk_level),
    }


def _matched_rule_indicators(message: str) -> list[str]:
    return [
        explanation
        for explanation, pattern in _FALLBACK_RULES
        if re.search(pattern, message, flags=re.IGNORECASE)
    ]


def _rule_fallback(message: str, reason: str) -> dict[str, Any]:
    indicators = _matched_rule_indicators(message)

    if len(indicators) >= 2:
        risk_level = "HIGH"
    elif indicators:
        risk_level = "MEDIUM"
    else:
        risk_level = "LOW"

    if not indicators:
        indicators = [
            "No configured English-language keyword indicators matched; this does not establish that the message is safe."
        ]

    return {
        "status": "success",
        "analysis_status": "Rule-based fallback (English indicators only)",
        "analysis_source": "rules",
        "message": reason,
        "risk_level": risk_level,
        "reasons": indicators,
        "recommended_action": _recommended_action(risk_level),
    }


def _recommended_action(risk_level: str) -> str:
    if risk_level == "HIGH":
        return (
            "Treat the message as suspicious. Do not click links, send money, "
            "or share codes; verify through an official channel."
        )
    if risk_level == "MEDIUM":
        return "Verify the sender and request through an official channel before acting."
    return (
        "No strong signal was found, but LOW is not a guarantee of safety. "
        "Verify unexpected requests independently."
    )


@app.route("/", methods=["GET"])
def home():
    return jsonify({
        "status": "success",
        "message": "CyberSOS Backend is running"
    })


@app.route("/analyze", methods=["POST"])
def analyze_message():
    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        return jsonify({
            "status": "error",
            "message": "Invalid JSON data; expected an object containing message."
        }), 400

    message = data.get("message")
    if not isinstance(message, str) or not message.strip():
        return jsonify({
            "status": "error",
            "message": "Please enter a non-empty message string."
        }), 400

    received_text = message.strip()
    model = app.extensions.get("sms_model")

    if model is None:
        assessment = _rule_fallback(
            received_text,
            "The ML model is unavailable; a limited English-language rule fallback was used.",
        )
    else:
        try:
            assessment = _ml_assessment(model, received_text)
        except Exception:
            app.logger.exception("SMS model inference failed; using rule fallback.")
            assessment = _rule_fallback(
                received_text,
                "ML inference failed; a limited English-language rule fallback was used.",
            )

    assessment["received_text"] = received_text
    return jsonify(assessment)


if __name__ == "__main__":
    app.run(
        host="127.0.0.1",
        port=5000,
        debug=False,
    )
