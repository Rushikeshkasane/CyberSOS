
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

# =====================================================
# 1. PROJECT PATH CONFIGURATION
# =====================================================

BASE_DIR = Path(__file__).resolve().parent.parent

if str(BASE_DIR) not in sys.path:
    sys.path.insert(0, str(BASE_DIR))

BACKEND_DIR = Path(__file__).resolve().parent

if str(BACKEND_DIR) not in sys.path:
    sys.path.insert(0, str(BACKEND_DIR))


# =====================================================
# 2. IMPORTS
# =====================================================

from flask import Flask, jsonify, request

from ml.url_detection.predict import (
    DEFAULT_MODEL_PATH as URL_PHISHING_MODEL_PATH
)

from backend.portable_predictor import PortablePredictor

from backend.services.sms_classifier import (
    HAM_RESULT,
    SPAM_RESULT,
    SmsClassifierUnavailable,
    classify_sms,
)

from backend.services.marathi_classifier import (
    MarathiClassifierUnavailable,
    MarathiPredictionFailed,
    classify_marathi,
)

from backend.services.url_classifier import (
    URLClassifierUnavailable,
    classify_url,
)

from backend.qr_inspection import qr_payload_blueprint

from backend.extensions import db, jwt


# =====================================================
# 3. FLASK APPLICATION
# =====================================================

app = Flask(
    __name__,
    instance_path=str(BACKEND_DIR / "instance")
)

app.logger.setLevel(logging.INFO)


# =====================================================
# 4. AUTHENTICATION CONFIGURATION
# =====================================================

os.makedirs(app.instance_path, exist_ok=True)

database_path = Path(
    app.instance_path,
    "cybersos.sqlite3"
).as_posix()

jwt_secret = os.environ.get("JWT_SECRET_KEY")

if not jwt_secret:

    if os.environ.get("CYBERSOS_ENV", "").casefold() == "production":
        raise RuntimeError(
            "JWT_SECRET_KEY must be configured in production."
        )

    jwt_secret_file = (
        Path(app.instance_path) / "jwt_secret.key"
    )

    try:
        jwt_secret = jwt_secret_file.read_text(
            encoding="utf-8"
        ).strip()

    except FileNotFoundError:

        jwt_secret = secrets.token_urlsafe(48)

        jwt_secret_file.write_text(
            jwt_secret,
            encoding="utf-8"
        )

        try:
            jwt_secret_file.chmod(0o600)
        except OSError:
            pass

    if len(jwt_secret) < 32:

        jwt_secret = secrets.token_urlsafe(48)

        jwt_secret_file.write_text(
            jwt_secret,
            encoding="utf-8"
        )

elif len(jwt_secret) < 32:

    raise RuntimeError(
        "JWT_SECRET_KEY must be at least 32 characters long."
    )


app.config.update(
    SQLALCHEMY_DATABASE_URI=f"sqlite:///{database_path}",
    SQLALCHEMY_TRACK_MODIFICATIONS=False,
    JWT_SECRET_KEY=jwt_secret,
    JWT_ACCESS_TOKEN_EXPIRES=timedelta(minutes=30),
)


# Initialize extensions

db.init_app(app)
jwt.init_app(app)


# =====================================================
# 5. AUTHENTICATION BLUEPRINT
# =====================================================

from backend.auth import auth_bp
from backend.auth.models import TokenBlocklist

app.register_blueprint(auth_bp)


# =====================================================
# 6. QR INSPECTION BLUEPRINT
# =====================================================

app.register_blueprint(qr_payload_blueprint)


# =====================================================
# 7. REQUEST AND RESPONSE LOGGING
# =====================================================

@app.before_request
def log_request_received():

    app.logger.info(
        "Request received method=%s path=%s",
        request.method,
        request.path,
    )


@app.after_request
def log_response_status(response):

    request_id = request.headers.get(
        "X-Request-ID", ""
    ).strip()

    if request_id and re.fullmatch(
        r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-"
        r"[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
        request_id,
    ):
        response.headers["X-Request-ID"] = request_id

    log_method = (
        app.logger.warning
        if response.status_code >= 400
        else app.logger.info
    )

    log_method(
        "Request completed method=%s path=%s status=%s request_id=%s",
        request.method,
        request.path,
        response.status_code,
        request_id or "none",
    )

    return response


# =====================================================
# 8. JWT TOKEN VALIDATION
# =====================================================

@jwt.token_in_blocklist_loader
def is_token_revoked(_jwt_header, jwt_payload):

    return (
        db.session.get(
            TokenBlocklist,
            jwt_payload["jti"]
        ) is not None
    )


@jwt.unauthorized_loader
def handle_missing_jwt(_reason):

    return jsonify({
        "success": False,
        "message": "Authorization token is required."
    }), 401


@jwt.invalid_token_loader
def handle_invalid_jwt(_reason):

    return jsonify({
        "success": False,
        "message": "Authorization token is invalid."
    }), 401


@jwt.expired_token_loader
def handle_expired_jwt(_jwt_header, _jwt_payload):

    return jsonify({
        "success": False,
        "message": "Authorization token has expired."
    }), 401


@jwt.revoked_token_loader
def handle_revoked_jwt(_jwt_header, _jwt_payload):

    return jsonify({
        "success": False,
        "message": "Authorization token has been revoked."
    }), 401


# Create database tables

with app.app_context():
    db.create_all()


# =====================================================
# 9. MODEL PATH CONFIGURATION
# =====================================================

MODEL_DIR = BASE_DIR / "ml" / "models"

SMS_MODEL_PATH = (
    BACKEND_DIR
    / "models"
    / "sms_portable.json"
)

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

MARATHI_MODEL_PATH = (
    MODEL_DIR
    / "three_class_multilingual_experimental_model.joblib"
)

MARATHI_VECTORIZER_PATH = (
    MODEL_DIR
    / "three_class_multilingual_experimental_vectorizer.joblib"
)


# =====================================================
# 10. LOAD MACHINE LEARNING MODELS
# =====================================================

sms_predictor = PortablePredictor(
    SMS_MODEL_PATH
)

three_class_model = joblib.load(
    THREE_CLASS_MODEL_PATH
)

three_class_vectorizer = joblib.load(
    THREE_CLASS_VECTORIZER_PATH
)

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
# 11. ENGLISH RULE INDICATORS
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
        if re.search(
            pattern,
            message,
            flags=re.IGNORECASE
        )
    ]


# =====================================================
# 12. RECOMMENDED ACTION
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
# 13. COMMON MESSAGE VALIDATION
# =====================================================

def read_message():

    data = request.get_json(silent=True)

    if not isinstance(data, dict):

        return None, (
            jsonify({
                "status": "error",
                "message": "Expected a JSON object."
            }),
            400
        )

    message = data.get("message")

    if not isinstance(message, str) or not message.strip():

        return None, (
            jsonify({
                "status": "error",
                "message": "Please enter a non-empty message."
            }),
            400
        )

    if len(message) > 5000:

        return None, (
            jsonify({
                "status": "error",
                "message": "Message is too long."
            }),
            400
        )

    return message.strip(), None


# =====================================================
# 14. URL VALIDATION
# =====================================================

def is_valid_http_url(url):

    if (
        not url
        or len(url) > 2048
        or "\\" in url
        or any(
            character.isspace()
            or ord(character) < 32
            or ord(character) == 127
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

        ascii_hostname = (
            hostname.encode("idna").decode("ascii")
        )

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


# =====================================================
# 15. METHOD NOT ALLOWED HANDLER
# =====================================================

@app.errorhandler(405)
def handle_method_not_allowed(error):

    path = request.path.rstrip("/")

    if path in {
        "/api/analyze-sms",
        "/api/predict-marathi"
    }:

        return jsonify({
            "success": False,
            "error": "method_not_allowed",
            "message": (
                "Only POST is supported for message analysis."
            )
        }), 405

    if path == "/api/analyze-url":

        return jsonify({
            "success": False,
            "error": "method_not_allowed",
            "message": (
                "Only POST is supported for URL analysis."
            )
        }), 405

    return error


# =====================================================
# 16. URL ANALYSIS API
# =====================================================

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


# =====================================================
# 17. ADVANCED SMS ANALYSIS API
# =====================================================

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

        portable_result = sms_predictor.predict(message)

        label = str(
            portable_result.get("label", "ham")
        ).lower()

        result = dict(
            SPAM_RESULT if label == "spam" else HAM_RESULT
        )

        result["model_version"] = "portable_fallback"

    return jsonify({
        "success": True,
        **result
    }), 200


# =====================================================
# 18. THREE-CLASS PREDICTION HELPER
# =====================================================

def generate_prediction(message, model, vectorizer):

    features = vectorizer.transform([message])

    prediction = int(
        model.predict(features)[0]
    )

    probabilities = model.predict_proba(features)[0]

    scores = {
        CLASS_NAMES[int(class_id)]: round(
            float(score) * 100,
            2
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
# 19. HOME AND HEALTH ENDPOINTS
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


@app.route("/api/health", methods=["GET"])
def health_check():

    return jsonify({
        "status": "healthy",
        "service": "CyberSOS Backend API",
        "version": "1.0.0"
    }), 200


# =====================================================
# 20. PORTABLE SMS PREDICTION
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
# 21. ANDROID MESSAGE ANALYZER
# =====================================================

@app.route("/analyze", methods=["POST"])
def analyze_message():

    message, error = read_message()

    if error is not None:
        return error

    try:

        result = sms_predictor.predict(message)

    except Exception:

        app.logger.exception(
            "Android message analysis inference failed."
        )

        return jsonify({
            "status": "error",
            "error": "service_unavailable",
            "message": (
                "Message analysis is temporarily unavailable."
            ),
        }), 503

    indicators = matched_indicators(message)

    label = result["label"]
    spam_score = result["spam_score"]
    matched_features = result["matched_features"]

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
        "analysis_status": (
            "Portable SMS ML prediction (experimental)"
        ),
        "analysis_source": (
            "hybrid" if indicators else "ml"
        ),
        "message": (
            f"The SMS model predicted {label}. "
            "Risk level also considers limited English rules. "
            "This prediction is not a guarantee of safety."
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
# 22. HYBRID ANDROID MESSAGE ANALYSIS
# Three-class primary + portable SMS secondary
# =====================================================

@app.route("/api/analyze-hybrid", methods=["POST"])
def analyze_hybrid():

    message, error = read_message()

    if error is not None:
        return error

    try:

        primary_result = generate_prediction(
            message,
            three_class_model,
            three_class_vectorizer,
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
            ),
        }), 503

    predicted_category = primary_result["predicted_category"]

    secondary_result = None

    try:

        secondary_result = sms_predictor.predict(message)

    except Exception:

        app.logger.exception(
            "Hybrid analysis: secondary SMS model inference failed."
        )

    indicators = matched_indicators(message)

    if predicted_category == "Scam / Fraud":
        risk_level = "HIGH"

    elif predicted_category == "General Spam":
        risk_level = "MEDIUM"

    else:
        risk_level = "LOW"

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
        ),
        *indicators,
    ]

    if secondary_result is None:

        secondary_status = "unavailable"
        secondary_prediction = None
        secondary_spam_score = None
        secondary_model = None

        reasons.append(
            "Secondary SMS model unavailable; assessment uses "
            "the primary model and rule indicators."
        )

    else:

        secondary_status = "available"
        secondary_prediction = secondary_result["label"]
        secondary_spam_score = secondary_result["spam_score"]
        secondary_model = secondary_result["model"]

        reasons.extend([
            f"Secondary SMS model prediction: {secondary_prediction}.",
            f"Secondary SMS spam score: {secondary_spam_score:.1%}.",
        ])

        if secondary_result["matched_features"] == 0:

            reasons.append(
                "The secondary SMS model found no known features; "
                "its prediction may be unreliable."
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
        "secondary_prediction": secondary_prediction,
        "secondary_spam_score": secondary_spam_score,
        "secondary_model": secondary_model,
        "secondary_status": secondary_status,
        "reasons": reasons,
        "recommended_action": recommended_action(risk_level),
        "received_text": message,
    }), 200


# =====================================================
# 23. THREE-CLASS SINGLE MESSAGE PREDICTION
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
# 24. EXPERIMENTAL MARATHI / MULTILINGUAL PREDICTION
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
# 25. MARATHI CLASSIFIER API
# =====================================================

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
            "message": (
                "Marathi message analysis is temporarily unavailable."
            )
        }), 503

    except MarathiPredictionFailed:

        return jsonify({
            "success": False,
            "error": "prediction_failed",
            "message": (
                "Marathi message analysis could not complete."
            )
        }), 500

    return jsonify({
        "success": True,
        "language": "Marathi",
        "classification_type": "binary_spam_detection",
        "received_text": message.strip(),
        **result,
    }), 200


# =====================================================
# 26. THREE-CLASS BATCH PREDICTION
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
# 27. START FLASK SERVER
# =====================================================

if __name__ == "__main__":

    app.run(
        host="0.0.0.0",
        port=5000,
        debug=False
    )
