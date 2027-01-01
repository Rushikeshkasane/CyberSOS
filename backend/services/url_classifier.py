"""Cached access to the URL phishing prediction pipeline."""

from __future__ import annotations

import logging
from functools import lru_cache
from pathlib import Path

from flask import current_app, has_app_context

from ml.url_detection.predict import (
    DEFAULT_MODEL_PATH,
    URLPrediction,
    load_model,
    predict_url,
)


logger = logging.getLogger(__name__)
PROJECT_ROOT = Path(__file__).resolve().parents[2]


class URLClassifierUnavailable(RuntimeError):
    """Raised when the URL model cannot load or make a prediction."""


def _configured_model_path() -> Path:
    configured = None
    if has_app_context():
        configured = current_app.config.get("CYBERSOS_URL_MODEL_PATH")

    path = Path(configured) if configured else DEFAULT_MODEL_PATH
    if not path.is_absolute():
        path = PROJECT_ROOT / path
    return path.resolve()


@lru_cache(maxsize=1)
def _load_pipeline(model_path: str):
    try:
        return load_model(Path(model_path))
    except Exception as exc:
        logger.exception("Could not load the configured URL phishing model.")
        raise URLClassifierUnavailable(
            "The URL phishing model is unavailable."
        ) from exc


def clear_model_cache() -> None:
    """Clear the cached model after a controlled configuration change."""
    _load_pipeline.cache_clear()


def classify_url(url: str) -> URLPrediction:
    try:
        pipeline = _load_pipeline(str(_configured_model_path()))
        return predict_url(url, pipeline)
    except URLClassifierUnavailable:
        raise
    except Exception as exc:
        logger.exception("URL phishing inference failed.")
        raise URLClassifierUnavailable(
            "The URL phishing model could not make a prediction."
        ) from exc
