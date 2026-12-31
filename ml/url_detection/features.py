"""URL-only feature extraction used by the phishing classifier."""

from __future__ import annotations

import ipaddress
from urllib.parse import urlsplit

import numpy as np
from sklearn.base import BaseEstimator, TransformerMixin


FEATURE_NAMES = (
    "url_length",
    "hostname_length",
    "number_of_dots",
    "number_of_hyphens",
    "number_of_digits",
    "has_ip_address",
    "has_suspicious_word",
    "uses_https",
    "number_of_subdomains",
)

SUSPICIOUS_WORDS = (
    "account",
    "bank",
    "bonus",
    "confirm",
    "credential",
    "free",
    "login",
    "password",
    "paypal",
    "secure",
    "signin",
    "suspended",
    "update",
    "verify",
    "wallet",
    "webscr",
)


def hostname_for_url(url: str) -> str:
    """Extract a hostname from URL text without making a network request."""
    value = url.strip()
    candidate = value if "://" in value or value.startswith("//") else f"//{value}"
    try:
        return (urlsplit(candidate).hostname or "").casefold()
    except ValueError:
        return ""


def extract_url_features(url: str) -> dict[str, float]:
    """Return hand-engineered lexical features for one URL."""
    value = url.strip()
    candidate = value if "://" in value or value.startswith("//") else f"//{value}"
    try:
        parsed = urlsplit(candidate)
        hostname = (parsed.hostname or "").casefold()
        scheme = parsed.scheme.casefold()
    except ValueError:
        hostname = ""
        scheme = ""

    try:
        ipaddress.ip_address(hostname)
        has_ip_address = 1.0
    except ValueError:
        has_ip_address = 0.0

    host_labels = hostname.rstrip(".").split(".") if hostname else []
    subdomain_count = max(len(host_labels) - 2, 0) if not has_ip_address else 0
    lowered_url = value.casefold()

    return {
        "url_length": float(len(value)),
        "hostname_length": float(len(hostname)),
        "number_of_dots": float(value.count(".")),
        "number_of_hyphens": float(value.count("-")),
        "number_of_digits": float(sum(character.isdigit() for character in value)),
        "has_ip_address": has_ip_address,
        "has_suspicious_word": float(
            any(word in lowered_url for word in SUSPICIOUS_WORDS)
        ),
        "uses_https": float(scheme == "https"),
        "number_of_subdomains": float(subdomain_count),
    }


class URLFeatureExtractor(BaseEstimator, TransformerMixin):
    """Convert a URL column into a dense matrix of lexical features."""

    def fit(self, X: object, y: object = None) -> URLFeatureExtractor:
        del X, y
        return self

    def transform(self, X: object) -> np.ndarray:
        urls = np.asarray(X, dtype=object).reshape(-1)
        rows = [
            [extract_url_features(str(url))[name] for name in FEATURE_NAMES]
            for url in urls
        ]
        return np.asarray(rows, dtype=np.float32)
