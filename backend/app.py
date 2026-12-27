import re
from pathlib import Path

from flask import Flask, jsonify, request
from portable_predictor import PortablePredictor

app = Flask(__name__)

# -------------------------
# Portable ML model
# -------------------------

MODEL_PATH = (
    Path(__file__).resolve().parent
    / "models"
    / "sms_portable.json"
)

sms_predictor = PortablePredictor(MODEL_PATH)

# The three-class model is not yet available in portable format.
# Do not substitute binary spam scores for scam predictions.

# -------------------------
# English rule indicators
# -------------------------

_RULES = (
    (
        "Mentions sensitive credentials",
        r"\b(?:otp|one[- ]time password|password|pin|cvv)\b"
    ),
    (
        "Uses urgency or account-threat language",
        r"\b(?:urgent|immediately|act now|suspended|blocked|verify now)\b"
    ),
    (
        "Contains a web link",
        r"(?:https?://|www\.)"
    ),
    (
        "Mentions a prize or reward",
        r"\b(?:prize|winner|claim|reward|cash|gift card)\b"
    ),
    (
        "Mentions a money transfer or fee",
        r"\b(?:send money|wire transfer|pay a fee|bank transfer)\b"
    ),
)


def matched_indicators(message):
    return [
        explanation
        for explanation, pattern in _RULES
        if re.search(pattern, message, flags=re.IGNORECASE)
    ]


def recommended_action(risk_level):
    if risk_level == "HIGH":
        return (
            "Do not click links, send money or share OTPs. "
            "Verify through an official channel."
        )

    if risk_level == "MEDIUM":
        return (
            "Verify the sender and request independently "
            "before taking action."
        )

    return (
        "No strong warning was found. This does not guarantee "
        "the message is safe. Verify unexpected requests."
    )


def read_message():
    data = request.get_json(silent=True)

    if not isinstance(data, dict):
        return None, (
            jsonify({
                "status": "error",
                "message": "Expected a JSON object."
            }), 400
        )

    message = data.get("message")

    if not isinstance(message, str) or not message.strip():
        return None, (
            jsonify({
                "status": "error",
                "message": "Please enter a non-empty message."
            }), 400
        )

    if len(message) > 5000:
        return None, (
            jsonify({
                "status": "error",
                "message": "Message is too long."
            }), 400
        )

    return message.strip(), None


# -------------------------
# Home endpoint
# -------------------------

@app.route("/", methods=["GET"])
def home():
    return jsonify({
        "status": "success",
        "message": "CyberSOS Backend is running",
        "sms_model": "sms-char-tfidf-v1",
        "three_class_model": "unavailable"
    })


# -------------------------
# Portable SMS prediction
# -------------------------

@app.route("/api/predict-sms", methods=["POST"])
def predict_sms():
    message, error = read_message()

    if error is not None:
        return error

    result = sms_predictor.predict(message)

    if result["matched_features"] == 0:
        warning = (
            "No known features matched. "
            "This prediction is unreliable."
        )
    elif result["label"] == "spam":
        warning = (
            "Potential spam. Verify the message before acting."
        )
    else:
        warning = (
            "No spam flag from this model. "
            "This does not guarantee safety."
        )

    return jsonify({
        "status": "success",
        **result,
        "warning": warning
    }), 200


# -------------------------
# Android message analyzer
# -------------------------

@app.route("/analyze", methods=["POST"])
def analyze_message():
    message, error = read_message()

    if error is not None:
        return error

    result = sms_predictor.predict(message)
    indicators = matched_indicators(message)

    label = result["label"]
    spam_score = result["spam_score"]
    matched_features = result["matched_features"]

    # These are heuristic warning levels, not fraud probabilities.
    if len(indicators) >= 2:
        risk_level = "HIGH"
    elif matched_features == 0:
        risk_level = "MEDIUM"
    elif label == "spam" and spam_score >= 0.75:
        risk_level = "HIGH"
    elif label == "spam" or indicators:
        risk_level = "MEDIUM"
    elif spam_score > 0.25:
        risk_level = "MEDIUM"
    else:
        risk_level = "LOW"

    reasons = [
        f"SMS model prediction: {label}.",
        f"Model spam score: {spam_score:.1%}.",
        *indicators
    ]

    if matched_features == 0:
        reasons.append(
            "No known features matched; prediction is unreliable."
        )

    reasons.append(
        "This model was trained on spam labels, not verified "
        "fraud labels. Scores are not safety probabilities."
    )

    return jsonify({
        "status": "success",
        "analysis_status": "Portable SMS ML prediction (experimental)",
        "analysis_source": "hybrid" if indicators else "ml",
        "message": (
            f"The SMS model predicted {label}. "
            "Risk level also considers limited English rules."
        ),
        "risk_level": risk_level,
        "reasons": reasons,
        "recommended_action": recommended_action(risk_level),
        "received_text": message,
        "model": result["model"],
        "spam_score": spam_score,
        "matched_features": matched_features
    }), 200


# -------------------------
# Three-class endpoints
# -------------------------

@app.route("/api/predict-scam", methods=["POST"])
def predict_scam():
    message, error = read_message()

    if error is not None:
        return error

    return jsonify({
        "status": "error",
        "error": "Three-class ML model is unavailable.",
        "message": (
            "The three-class model must be exported to a "
            "compatible portable format before this route can run."
        )
    }), 503


@app.route("/api/predict-scam/batch", methods=["POST"])
def predict_scam_batch():
    data = request.get_json(silent=True)

    if not isinstance(data, dict):
        return jsonify({
            "error": "Expected a JSON object."
        }), 400

    messages = data.get("messages")

    if not isinstance(messages, list) or not messages:
        return jsonify({
            "error": "Messages must be a non-empty list."
        }), 400

    if len(messages) > 100:
        return jsonify({
            "error": "Maximum 100 messages allowed."
        }), 400

    if not all(
        isinstance(msg, str) and msg.strip() and len(msg) <= 5000
        for msg in messages
    ):
        return jsonify({
            "error": "Every message must be a non-empty string "
                     "of at most 5000 characters."
        }), 400

    return jsonify({
        "status": "error",
        "error": "Three-class ML model is unavailable."
    }), 503


# -------------------------
# Start local server
# -------------------------

if __name__ == "__main__":
    app.run(
        host="127.0.0.1",
        port=5000,
        debug=False
    )