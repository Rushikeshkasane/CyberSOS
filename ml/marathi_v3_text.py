"""Reusable fitted-pipeline text normalization for Marathi v3."""

from __future__ import annotations

import unicodedata
from typing import Any

from sklearn.base import BaseEstimator, TransformerMixin


class NFCNormalizer(BaseEstimator, TransformerMixin):
    def fit(self, values: Any, labels: Any = None) -> NFCNormalizer:
        return self

    def transform(self, values: Any) -> list[str]:
        return [unicodedata.normalize("NFC", str(value)) for value in values]


def predict_with_threshold(
    pipeline: Any,
    messages: list[str],
    threshold: float,
    score_type: str,
) -> list[int]:
    if score_type == "spam_probability":
        scores = pipeline.predict_proba(messages)[:, 1]
    elif score_type == "decision_function":
        scores = pipeline.decision_function(messages)
    else:
        raise ValueError(f"Unknown score type: {score_type}")
    return [int(score >= threshold) for score in scores]
