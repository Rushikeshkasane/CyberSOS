"""Load and use the URL phishing pipeline without visiting submitted URLs."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

import joblib
import numpy as np
import pandas as pd


PROJECT_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_MODEL_PATH = (
    PROJECT_ROOT
    / "ml"
    / "models"
    / "url_detection"
    / "url_phishing_pipeline_candidate.joblib"
)


class URLClassifier(Protocol):
    classes_: np.ndarray

    def predict(self, X: pd.DataFrame) -> np.ndarray: ...

    def predict_proba(self, X: pd.DataFrame) -> np.ndarray: ...


@dataclass(frozen=True)
class URLPrediction:
    label: str
    confidence: float
    warning: str


def load_model(model_path: Path = DEFAULT_MODEL_PATH) -> URLClassifier:
    """Load the complete fitted feature and classification pipeline."""
    if not model_path.is_file():
        raise FileNotFoundError(f"Trained URL model not found: {model_path}")

    model = joblib.load(model_path)
    if (
        not callable(getattr(model, "predict", None))
        or not callable(getattr(model, "predict_proba", None))
        or not hasattr(model, "classes_")
    ):
        raise TypeError("Saved URL model must provide predict, predict_proba, and classes_.")
    return model


def predict_url(url: str, model: URLClassifier) -> URLPrediction:
    """Classify URL text and return its predicted label, score, and safety warning."""
    if not isinstance(url, str) or not url.strip():
        raise ValueError("URL must be a non-empty string.")

    model_input = pd.DataFrame({"url": [url.strip()]})
    predictions = model.predict(model_input)
    probabilities = np.asarray(model.predict_proba(model_input), dtype=float)
    classes = list(model.classes_)

    if set(classes) != {"legitimate", "phishing"}:
        raise ValueError("The URL model must contain legitimate and phishing classes.")
    if len(predictions) != 1 or probabilities.shape != (1, len(classes)):
        raise ValueError("The URL model returned an invalid prediction shape.")

    label = str(predictions[0])
    if label not in classes:
        raise ValueError(f"The URL model returned an unknown class: {label}")
    confidence = float(probabilities[0, classes.index(predictions[0])])
    if not np.isfinite(confidence) or not 0.0 <= confidence <= 1.0:
        raise ValueError("The URL model returned an invalid confidence score.")

    if label == "phishing":
        warning = "Potential phishing URL detected. Do not open it or enter credentials."
    else:
        warning = (
            "No phishing detected by this model. Still verify the source before "
            "opening; this result is not a safety guarantee."
        )

    return URLPrediction(label=label, confidence=confidence, warning=warning)


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Classify URL text locally without opening or visiting it."
    )
    parser.add_argument("url", help="URL text to analyze")
    parser.add_argument(
        "--model",
        type=Path,
        default=DEFAULT_MODEL_PATH,
        help=f"Fitted model path (default: {DEFAULT_MODEL_PATH})",
    )
    args = parser.parse_args()

    result = predict_url(args.url, load_model(args.model))
    print(f"Prediction: {result.label}")
    print(f"Model confidence: {result.confidence:.1%}")
    print(f"Warning: {result.warning}")


if __name__ == "__main__":
    main()
