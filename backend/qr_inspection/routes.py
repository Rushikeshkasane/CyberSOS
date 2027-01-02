from flask import Blueprint, current_app, jsonify, request
from werkzeug.exceptions import RequestEntityTooLarge

from .analyzer import SUPPORTED_TYPES, analyze_payload


MAX_PAYLOAD_LENGTH = 5000
MAX_REQUEST_BYTES = 64 * 1024
qr_payload_blueprint = Blueprint("qr_payload", __name__)


def _error(code, message, status):
    return jsonify({
        "success": False,
        "error": code,
        "message": message,
    }), status


@qr_payload_blueprint.route("/api/qr/analyze", methods=["POST"])
def analyze_qr_payload():
    if request.mimetype != "application/json":
        return _error(
            "invalid_content_type",
            "Content-Type must be application/json.",
            400,
        )

    request.max_content_length = MAX_REQUEST_BYTES
    try:
        data = request.get_json(silent=True)
    except RequestEntityTooLarge:
        return _error(
            "payload_too_long",
            f"The request body must be at most {MAX_REQUEST_BYTES} bytes.",
            413,
        )
    if not isinstance(data, dict):
        return _error(
            "invalid_json",
            "Expected a valid JSON object.",
            400,
        )

    payload = data.get("payload")
    if not isinstance(payload, str):
        return _error(
            "invalid_payload",
            "The payload field must be a string.",
            400,
        )
    payload = payload.strip()
    if not payload:
        return _error(
            "empty_payload",
            "The payload must not be empty.",
            400,
        )
    if len(payload) > MAX_PAYLOAD_LENGTH:
        return _error(
            "payload_too_long",
            f"The payload must be at most {MAX_PAYLOAD_LENGTH} characters.",
            413,
        )

    payload_type = data.get("payload_type")
    if not isinstance(payload_type, str):
        return _error(
            "invalid_payload_type",
            "payload_type must be URL, UPI, TEXT, or OTHER.",
            400,
        )
    payload_type = payload_type.upper()
    if payload_type not in SUPPORTED_TYPES:
        return _error(
            "invalid_payload_type",
            "payload_type must be URL, UPI, TEXT, or OTHER.",
            400,
        )

    try:
        result = analyze_payload(payload, payload_type)
    except Exception as exc:
        current_app.logger.error(
            "QR payload analysis failed (%s)",
            type(exc).__name__,
        )
        return _error(
            "internal_processing_error",
            "The QR payload could not be analyzed.",
            500,
        )
    return jsonify(result), 200
