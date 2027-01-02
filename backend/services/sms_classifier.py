"""Lazy access to the experimental Marathi spam/ham pipeline."""

from __future__ import annotations

import logging
from functools import lru_cache
from pathlib import Path
from typing import Any

import joblib
from flask import current_app, has_app_context


logger = logging.getLogger(__name__)
PROJECT_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_MODEL_PATH = (
    PROJECT_ROOT
    / "ml_practice"
    / "saved_models"
    / "sms_advanced_pipeline_v2.joblib"
)

SPAM_RESULT = {
    "prediction": "spam",
    "status": "suspicious",
    "risk_level": "high",
    "user_message": "This message matches patterns commonly associated with SMS scams or spam.",
    "reasons": [
        "Advanced SMS ML classifier predicted spam pattern.",
        "Message content matches suspicious phishing or promotional patterns.",
        "High risk warning flags triggered."
    ],
    "recommendation": (
        "Do not share your OTP, PIN or password. Avoid unknown links "
        "and verify with the official service."
    ),
    "model_version": "advanced_v2",
    "disclaimer": "Spam does not confirm fraud; ham does not guarantee safety.",
}

HAM_RESULT = {
    "prediction": "ham",
    "status": "likely_safe",
    "risk_level": "low",
    "user_message": (
        "No obvious spam pattern was detected by the ML classifier. This does not guarantee safety."
    ),
    "reasons": [
        "Advanced SMS ML classifier predicted legitimate (ham) pattern.",
        "No standard scam or phishing indicators detected."
    ],
    "recommendation": (
        "Remain cautious and verify sensitive requests through official channels."
    ),
    "model_version": "advanced_v2",
    "disclaimer": "Spam does not confirm fraud; ham does not guarantee safety.",
}


class SmsClassifierUnavailable(RuntimeError):
    """Raised when the configured model cannot safely serve predictions."""


def _configured_model_path() -> Path:
    configured: Any = None
    if has_app_context():
        configured = current_app.config.get("CYBERSOS_SMS_MODEL_PATH")

    path = Path(configured) if configured else DEFAULT_MODEL_PATH
    if not path.is_absolute():
        path = PROJECT_ROOT / path
    return path.resolve()


@lru_cache(maxsize=1)
def _load_pipeline(model_path: str) -> Any:
    try:
        pipeline = joblib.load(Path(model_path))
        predict = getattr(pipeline, "predict", None)
        classes = getattr(pipeline, "classes_", None)
        if not callable(predict) or classes is None:
            raise TypeError("The loaded artifact is not a fitted classifier pipeline.")
        if {str(label) for label in classes} != {"ham", "spam"}:
            raise ValueError("The model must expose exactly the ham and spam labels.")
        return pipeline
    except Exception as exc:
        logger.exception("Could not load the configured SMS classification model.")
        raise SmsClassifierUnavailable(
            "The SMS classification model is unavailable."
        ) from exc


def clear_model_cache() -> None:
    """Clear the cached model, primarily for controlled configuration changes."""
    _load_pipeline.cache_clear()


def classify_sms(message: str) -> dict[str, str]:
    if not isinstance(message, str) or not message.strip():
        raise ValueError("message must be a non-empty string")

    try:
        pipeline = _load_pipeline(str(_configured_model_path()))
        prediction = pipeline.predict([message])
        if len(prediction) != 1:
            raise ValueError("The model returned an unexpected number of predictions.")
        label = str(prediction[0])
        if label == "spam":
            return dict(SPAM_RESULT)
        if label == "ham":
            return dict(HAM_RESULT)
        raise ValueError("The model returned an unsupported label.")
    except SmsClassifierUnavailable:
        raise
    except Exception as exc:
        logger.exception("SMS classification inference failed.")
        raise SmsClassifierUnavailable(
            "The SMS classification model could not make a prediction."
        ) from exc
