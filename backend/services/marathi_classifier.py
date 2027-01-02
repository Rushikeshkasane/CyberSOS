"""Inference service for the experimental Marathi spam/ham pipeline."""

from __future__ import annotations

import logging
import os
import sys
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
    / "sms_advanced_pipeline_v3.joblib"
)
MODEL_NAME = "marathi_advanced_v3"


class MarathiClassifierUnavailable(RuntimeError):
    """Raised when the configured Marathi model cannot be loaded."""


class MarathiPredictionFailed(RuntimeError):
    """Raised when the Marathi model cannot classify a message."""


def _configured_model_path() -> Path:
    configured: Any = None
    if has_app_context():
        configured = current_app.config.get("CYBERSOS_MARATHI_MODEL_PATH")

    path = Path(configured) if configured else DEFAULT_MODEL_PATH
    if not path.is_absolute():
        path = PROJECT_ROOT / path
    return path.resolve()


@lru_cache(maxsize=1)
def _load_pipeline(model_path: str) -> Any:
    try:
        # The serialized pipeline references ml.marathi_v3_text.NFCNormalizer.
        root = str(PROJECT_ROOT)
        if root not in sys.path:
            sys.path.insert(0, root)
        pipeline = joblib.load(Path(model_path))
        predict = getattr(pipeline, "predict", None)
        classes = getattr(pipeline, "classes_", None)
        if not callable(predict) or classes is None:
            raise TypeError("The artifact is not a fitted classifier pipeline.")
        if {str(label).casefold() for label in classes} != {"ham", "spam"}:
            raise ValueError("The Marathi model must expose ham and spam classes.")
        return pipeline
    except Exception as exc:
        logger.exception("Could not load the configured Marathi classifier.")
        raise MarathiClassifierUnavailable(
            "The Marathi classification model is unavailable."
        ) from exc


def clear_model_cache() -> None:
    """Clear the cached model for controlled configuration changes and tests."""
    _load_pipeline.cache_clear()


def classify_marathi(message: str) -> dict[str, Any]:
    if not isinstance(message, str) or not message.strip():
        raise ValueError("message must be a non-empty string")

    try:
        pipeline = _load_pipeline(str(_configured_model_path()))
    except MarathiClassifierUnavailable:
        raise

    try:
        predictions = pipeline.predict([message.strip()])
        if len(predictions) != 1:
            raise ValueError("The model returned an unexpected number of predictions.")
        prediction = str(predictions[0]).casefold()
        if prediction not in {"ham", "spam"}:
            raise ValueError("The model returned an unsupported class.")
    except Exception as exc:
        logger.exception("Marathi classification inference failed.")
        raise MarathiPredictionFailed(
            "The Marathi classification model could not make a prediction."
        ) from exc

    is_spam = prediction == "spam"
    return {
        "prediction": prediction.upper(),
        "risk_level": "MEDIUM" if is_spam else "LOW",
        "reasons": [],
        "recommended_action": (
            "Treat this as potentially unwanted. Do not follow links or share "
            "OTPs or banking details; verify requests through an official channel."
            if is_spam
            else "No spam pattern was classified. This does not guarantee safety; "
            "verify unexpected requests independently."
        ),
        "model_name": MODEL_NAME,
        "message": (
            f"The experimental Marathi model classified this message as "
            f"{prediction.upper()}. Spam is not confirmation of fraud."
            if is_spam
            else "The experimental Marathi model classified this message as HAM. "
            "This does not guarantee that the message is safe."
        ),
    }
