import ipaddress
import logging
import os
import re
import secrets
import sys
import joblib
from datetime import timedelta
from pathlib import Path
from urllib.parse import urlsplit

BASE_DIR = Path(__file__).resolve().parent.parent
if str(BASE_DIR) not in sys.path:
    sys.path.insert(0, str(BASE_DIR))
BACKEND_DIR = Path(__file__).resolve().parent
if str(BACKEND_DIR) not in sys.path:
    sys.path.insert(0, str(BACKEND_DIR))

from flask import Flask, jsonify, request
from portable_predictor import PortablePredictor
from services.sms_classifier import SmsClassifierUnavailable, classify_sms
from services.marathi_classifier import (
    MarathiClassifierUnavailable,
    MarathiPredictionFailed,
    classify_marathi,
)
from qr_inspection import qr_payload_blueprint
from ml.url_detection.predict import DEFAULT_MODEL_PATH as URL_PHISHING_MODEL_PATH
from backend.services.url_classifier import URLClassifierUnavailable, classify_url

app = Flask(__name__)
app.logger.setLevel(logging.INFO)
app.register_blueprint(qr_payload_blueprint)


@app.before_request
def log_request_received():
    app.logger.info(
        "Request received method=%s path=%s",
        request.method,
        request.path,
    )


@app.after_request
def log_response_status(response):
    log_method = (
        app.logger.warning
        if response.status_code >= 400
        else app.logger.info
    )
    log_method(
        "Request completed method=%s path=%s status=%s",
        request.method,
        request.path,
        response.status_code,
    )
    return response


# =====================================================
# 1. PATH CONFIGURATION
# =====================================================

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

app.config.setdefault(
    "CYBERSOS_MARATHI_MODEL_PATH",
    os.environ.get(
        "CYBERSOS_MARATHI_MODEL_PATH",
        str(
            BASE_DIR
            / "ml_practice"
            / "saved_models"
            / "sms_advanced_pipeline_v3.joblib"
        ),
    ),
)

app.config.setdefault(
    "CYBERSOS_URL_MODEL_PATH",
    os.environ.get(
        "CYBERSOS_URL_MODEL_PATH",
        str(URL_PHISHING_MODEL_PATH),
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
        if re.search(pattern, message, flags=re.IGNORECASE)
    ]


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


def is_valid_http_url(url):
    if (
        not url
        or len(url) > 2048
        or "\\" in url
        or any(
            character.isspace() or ord(character) < 32 or ord(character) == 127
            for character in url
        )
        or re.search(r"%(?![0-9a-fA-F]{2})", url)
    ):
        return False

    try:
        parsed = urlsplit(url)
        hostname = parsed.hostname
        parsed.port
    except ValueError:
        return False

    if (
        parsed.scheme.casefold() not in {"http", "https"}
        or not parsed.netloc
        or not hostname
    ):
        return False

    try:
        ipaddress.ip_address(hostname)
        return True
    except ValueError:
        pass

    try:
        ascii_hostname = hostname.encode("idna").decode("ascii")
    except UnicodeError:
        return False

    if len(ascii_hostname) > 253:
        return False
    labels = ascii_hostname.rstrip(".").split(".")
    return all(
        label
        and len(label) <= 63
        and re.fullmatch(r"[A-Za-z0-9-]+", label)
        and not label.startswith("-")
        and not label.endswith("-")
        for label in labels
    )


@app.errorhandler(405)
def handle_method_not_allowed(error):
    path = request.path.rstrip("/")
    if path in {"/api/analyze-sms", "/api/analyze-hybrid", "/api/predict-marathi"}:
        return jsonify({
            "success": False,
            "error": "method_not_allowed",
            "message": "Only POST is supported for message analysis."
        }), 405

    if path == "/api/analyze-url":
        return jsonify({
            "success": False,
            "error": "method_not_allowed",
            "message": "Only POST is supported for URL analysis."
        }), 405

    return error


@app.errorhandler(404)
def handle_missing_auth_route(error):
    if request.path.rstrip("/") in {"/login", "/register"}:
        return jsonify({
            "success": False,
            "error": "endpoint_not_implemented",
            "message": "Authentication endpoints are not implemented by this backend.",
        }), 404

    return error


@app.route(
    "/api/analyze-url/",
    methods=["POST"],
    strict_slashes=False,
    provide_automatic_options=False,
)
def analyze_url():
    if request.mimetype != "application/json":
        return jsonify({
            "success": False,
            "error": "invalid_content_type",
            "message": "Content-Type must be application/json.",
        }), 400

    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        return jsonify({
            "success": False,
            "error": "invalid_json",
            "message": "Expected a JSON object.",
        }), 400

    url = data.get("url")
    if not isinstance(url, str):
        return jsonify({
            "success": False,
            "error": "invalid_url",
            "message": "The url field must be a string.",
        }), 400
    if not url.strip():
        return jsonify({
            "success": False,
            "error": "empty_url",
            "message": "The URL must not be empty.",
        }), 400
    if len(url) > 2048:
        return jsonify({
            "success": False,
            "error": "url_too_long",
            "message": "The URL must be 2048 characters or fewer.",
        }), 400
    if not is_valid_http_url(url):
        return jsonify({
            "success": False,
            "error": "malformed_url",
            "message": "Enter a valid absolute HTTP or HTTPS URL.",
        }), 400

    try:
        result = classify_url(url)
    except URLClassifierUnavailable:
        return jsonify({
            "success": False,
            "error": "service_unavailable",
            "message": "URL analysis is temporarily unavailable.",
        }), 503

    return jsonify({
        "success": True,
        "url": url,
        "predicted_class": result.label,
        "model_score": result.confidence,
        "warning": result.warning,
        "disclaimer": (
            "This model detects phishing patterns, not every malicious URL. "
            "A legitimate prediction does not guarantee safety."
        ),
    }), 200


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

@app.route("/", methods=["GET"])
def home():

    return jsonify({
        "status": "success",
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

    try:
        result = sms_predictor.predict(message)
    except Exception:
        app.logger.exception("Android message analysis inference failed.")
        return jsonify({
            "status": "error",
            "error": "service_unavailable",
            "message": "Message analysis is temporarily unavailable.",
        }), 503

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
# HYBRID ANDROID MESSAGE ANALYSIS
# Three-class primary + portable SMS secondary
# =====================================================

@app.route("/api/analyze-hybrid", methods=["POST"])
def analyze_hybrid():

    message, error = read_message()

    if error is not None:
        return error

    # Primary classifier: three-class scam model
    try:
        primary_result = generate_prediction(
            message,
            three_class_model,
            three_class_vectorizer
        )
    except Exception:
        app.logger.exception(
            "Hybrid analysis: three-class model inference failed."
        )
        return jsonify({
            "status": "error",
            "error": "primary_model_unavailable",
            "message": (
                "The primary scam classification service "
                "is temporarily unavailable."
            )
        }), 503

    predicted_category = primary_result["predicted_category"]

    # Secondary classifier: portable binary SMS model
    secondary_result = None

    try:
        secondary_result = sms_predictor.predict(message)
    except Exception:
        app.logger.exception(
            "Hybrid analysis: secondary SMS model inference failed."
        )

    # Additional rule-based indicators
    indicators = matched_indicators(message)

    # Primary risk assessment
    if predicted_category == "Scam / Fraud":
        risk_level = "HIGH"
    elif predicted_category == "General Spam":
        risk_level = "MEDIUM"
    else:
        risk_level = "LOW"

    # Escalate risk when independent warning indicators are present
    if len(indicators) >= 2:
        risk_level = "HIGH"
    elif indicators and risk_level == "LOW":
        risk_level = "MEDIUM"

    reasons = [
        f"Primary three-class model prediction: {predicted_category}.",
        "Three-class model scores: "
        + ", ".join(
            f"{name}: {score:.2f}%"
            for name, score in primary_result["model_scores"].items()
        )
    ]

    reasons.extend(indicators)

    if secondary_result is not None:
        sms_label = secondary_result["label"]
        spam_score = secondary_result["spam_score"]
        matched_features = secondary_result["matched_features"]

        reasons.append(
            f"Secondary SMS model prediction: {sms_label}."
        )
        reasons.append(
            f"Secondary SMS spam score: {spam_score:.1%}."
        )

        if matched_features == 0:
            reasons.append(
                "The secondary SMS model found no known features; "
                "its prediction may be unreliable."
            )
        secondary_status = "available"
    else:
        secondary_status = "unavailable"
        reasons.append(
            "Secondary SMS model unavailable; "
            "assessment uses the primary model and rule indicators."
        )

    reasons.append(
        "Model scores are classification outputs, not guaranteed "
        "probabilities of fraud or proof that a message is safe."
    )

    return jsonify({
        "status": "success",
        "analysis_status": (
            "Three-class primary classification with "
            "portable SMS secondary analysis"
        ),
        "analysis_source": "hybrid",
        "message": (
            f"The primary model classified this message as "
            f"{predicted_category}. "
            f"Final warning level: {risk_level}."
        ),
        "risk_level": risk_level,
        "prediction": predicted_category,
        "classification_type": "three_class_scam_detection",
        "model_name": "three_class_model.joblib",
        "model_scores": primary_result["model_scores"],
        "secondary_prediction": (
            secondary_result["label"]
            if secondary_result is not None
            else None
        ),
        "secondary_spam_score": (
            secondary_result["spam_score"]
            if secondary_result is not None
            else None
        ),
        "secondary_model": (
            secondary_result["model"]
            if secondary_result is not None
            else None
        ),
        "secondary_status": secondary_status,
        "reasons": reasons,
        "recommended_action": recommended_action(risk_level),
        "received_text": message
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


@app.route("/api/predict-marathi", methods=["POST"])
def predict_marathi():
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
        result = classify_marathi(message)
    except MarathiClassifierUnavailable:
        return jsonify({
            "success": False,
            "error": "service_unavailable",
            "message": "Marathi message analysis is temporarily unavailable."
        }), 503
    except MarathiPredictionFailed:
        return jsonify({
            "success": False,
            "error": "prediction_failed",
            "message": "Marathi message analysis could not complete."
        }), 500

    return jsonify({
        "success": True,
        "language": "Marathi",
        "classification_type": "binary_spam_detection",
        "received_text": message.strip(),
        **result,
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

if __name__ == "__main__":
    app.run(
        host="0.0.0.0",
        port=5000,
        debug=False,
        use_reloader=False
    )

