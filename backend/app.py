<<<<<<< HEAD

import os
import re
import joblib
from pathlib import Path

from flask import Flask, jsonify, request
from portable_predictor import PortablePredictor
from services.sms_classifier import SmsClassifierUnavailable, classify_sms

app = Flask(__name__)

# =====================================================
# 1. PATH CONFIGURATION
# =====================================================

BASE_DIR = Path(__file__).resolve().parent.parent
MODEL_DIR = BASE_DIR / "ml" / "models"

# Portable SMS model
SMS_MODEL_PATH = (
    Path(__file__).resolve().parent
    / "models"
    / "sms_portable.json"
)

# Existing production three-class model
THREE_CLASS_MODEL_PATH = (
    MODEL_DIR / "three_class_model.joblib"
)

THREE_CLASS_VECTORIZER_PATH = (
    MODEL_DIR / "three_class_tfidf_vectorizer.joblib"
)

app.config.setdefault(
    "CYBERSOS_SMS_MODEL_PATH",
    os.environ.get(
        "CYBERSOS_SMS_MODEL_PATH",
        str(
            BASE_DIR
            / "ml_practice"
            / "saved_models"
            / "sms_advanced_pipeline_v2.joblib"
        ),
    ),
)

# Experimental multilingual model
MARATHI_MODEL_PATH = (
    MODEL_DIR / "three_class_multilingual_experimental_model.joblib"
)

MARATHI_VECTORIZER_PATH = (
    MODEL_DIR / "three_class_multilingual_experimental_vectorizer.joblib"
)

# =====================================================
# 2. LOAD MODELS
# =====================================================

# Existing portable SMS predictor
sms_predictor = PortablePredictor(SMS_MODEL_PATH)

# Production three-class model
three_class_model = joblib.load(
    THREE_CLASS_MODEL_PATH
)

three_class_vectorizer = joblib.load(
    THREE_CLASS_VECTORIZER_PATH
)

# Experimental multilingual model
marathi_model = joblib.load(
    MARATHI_MODEL_PATH
)

marathi_vectorizer = joblib.load(
    MARATHI_VECTORIZER_PATH
)

CLASS_NAMES = {
    0: "Legitimate",
    1: "General Spam",
    2: "Scam / Fraud"
}

print("SMS portable model loaded successfully!")
print("Three-class scam model loaded successfully!")
print("Experimental multilingual model loaded successfully!")

# =====================================================
# 3. ENGLISH RULE INDICATORS
# =====================================================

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
=======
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
>>>>>>> 8df58818 (Update Flask message analyzer and ML training tests)
        if re.search(pattern, message, flags=re.IGNORECASE)
    ]


<<<<<<< HEAD
# =====================================================
# 4. RECOMMENDED ACTION
# =====================================================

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


# =====================================================
# 5. COMMON MESSAGE VALIDATION
# =====================================================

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


@app.errorhandler(405)
def handle_method_not_allowed(error):
    if request.path.rstrip("/") == "/api/analyze-sms":
        return jsonify({
            "success": False,
            "error": "method_not_allowed",
            "message": "Only POST is supported for SMS analysis."
        }), 405

    return error


@app.route(
    "/api/analyze-sms/",
    methods=["POST"],
    strict_slashes=False,
    provide_automatic_options=False,
)
def analyze_sms_advanced():
    if request.mimetype != "application/json":
        return jsonify({
            "success": False,
            "error": "invalid_content_type",
            "message": "Content-Type must be application/json."
        }), 400

    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        return jsonify({
            "success": False,
            "error": "invalid_json",
            "message": "Expected a JSON object."
        }), 400

    message = data.get("message")
    if not isinstance(message, str):
        return jsonify({
            "success": False,
            "error": "invalid_message",
            "message": "The message field must be a string."
        }), 400

    if not message.strip():
        return jsonify({
            "success": False,
            "error": "empty_message",
            "message": "The message must not be empty."
        }), 400

    if len(message) > 5000:
        return jsonify({
            "success": False,
            "error": "message_too_long",
            "message": "The message must be 5000 characters or fewer."
        }), 400

    try:
        result = classify_sms(message)
    except SmsClassifierUnavailable:
        return jsonify({
            "success": False,
            "error": "service_unavailable",
            "message": "SMS analysis is temporarily unavailable."
        }), 503

    return jsonify({"success": True, **result}), 200


# =====================================================
# 6. COMMON THREE-CLASS PREDICTION HELPER
# =====================================================

def generate_prediction(message, model, vectorizer):

    features = vectorizer.transform([message])

    prediction = int(model.predict(features)[0])

    probabilities = model.predict_proba(features)[0]

    scores = {
        CLASS_NAMES[int(class_id)]: round(
            float(score) * 100, 2
        )
        for class_id, score in zip(
            model.classes_,
            probabilities
        )
    }

    return {
        "predicted_class": prediction,
        "predicted_category": CLASS_NAMES[prediction],
        "model_scores": scores
    }


# =====================================================
# 7. HOME ENDPOINT
# =====================================================

=======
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


>>>>>>> 8df58818 (Update Flask message analyzer and ML training tests)
@app.route("/", methods=["GET"])
def home():

    return jsonify({
        "status": "success",
<<<<<<< HEAD
        "message": "CyberSOS Backend is running",
        "sms_model": "sms-char-tfidf-v1",
        "three_class_model": "available",
        "multilingual_experimental_model": "available"
    }), 200


# =====================================================
# 8. PORTABLE SMS PREDICTION
# =====================================================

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


# =====================================================
# 9. ANDROID MESSAGE ANALYZER
# =====================================================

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

    # Heuristic warning levels, not fraud probabilities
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


# =====================================================
# 10. THREE-CLASS SINGLE MESSAGE PREDICTION
# =====================================================

@app.route("/api/predict-scam", methods=["POST"])
def predict_scam():

    message, error = read_message()

    if error is not None:
        return error

    result = generate_prediction(
        message,
        three_class_model,
        three_class_vectorizer
    )

    return jsonify({
        "status": "success",
        "message": message,
        **result
    }), 200


# =====================================================
# 11. EXPERIMENTAL MARATHI / MULTILINGUAL PREDICTION
# =====================================================

@app.route(
    "/api/predict-scam/marathi-experimental",
    methods=["POST"]
)
def predict_scam_marathi_experimental():

    message, error = read_message()

    if error is not None:
        return error

    result = generate_prediction(
        message,
        marathi_model,
        marathi_vectorizer
    )

    return jsonify({
        "status": "success",
        "experimental": True,
        "evaluation_warning": (
            "Marathi performance has not been independently "
            "validated. Do not rely on this prediction for "
            "safety decisions."
        ),
        "message": message,
        **result
    }), 200


# =====================================================
# 12. THREE-CLASS BATCH PREDICTION
# =====================================================

@app.route("/api/predict-scam/batch", methods=["POST"])
def predict_scam_batch():

    data = request.get_json(silent=True)

    if not isinstance(data, dict):
        return jsonify({
            "status": "error",
            "error": "Expected a JSON object."
        }), 400

    messages = data.get("messages")

    if not isinstance(messages, list) or not messages:
        return jsonify({
            "status": "error",
            "error": "Messages must be a non-empty list."
        }), 400

    if len(messages) > 100:
        return jsonify({
            "status": "error",
            "error": "Maximum 100 messages allowed."
        }), 400

    if not all(
        isinstance(msg, str)
        and msg.strip()
        and len(msg) <= 5000
        for msg in messages
    ):
        return jsonify({
            "status": "error",
            "error": (
                "Every message must be a non-empty string "
                "of at most 5000 characters."
            )
        }), 400

    results = []

    for message in messages:

        message = message.strip()

        result = generate_prediction(
            message,
            three_class_model,
            three_class_vectorizer
        )

        results.append({
            "message": message,
            **result
        })

    return jsonify({
        "status": "success",
        "total_messages": len(results),
        "results": results
    }), 200


# =====================================================
# 13. START FLASK SERVER
# =====================================================
=======
        "message": "CyberSOS Backend is running"
    })
>>>>>>> 8df58818 (Update Flask message analyzer and ML training tests)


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
<<<<<<< HEAD

    app.run(
        host="127.0.0.1",
        port=5000,
        debug=False
=======
    app.run(
        host="127.0.0.1",
        port=5000,
        debug=False,
>>>>>>> 8df58818 (Update Flask message analyzer and ML training tests)
    )
