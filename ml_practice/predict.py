"""Predict a dataset-style spam/ham label for one SMS message."""

from __future__ import annotations

import argparse
from pathlib import Path

import joblib


MODEL_DIR = Path(__file__).resolve().parent / "saved_models"
VECTORIZER_PATH = MODEL_DIR / "tfidf_vectorizer.joblib"
MODEL_PATH = MODEL_DIR / "multinomial_nb_model.joblib"


def predict_message(message: str) -> str:
    message = message.strip()
    if not message:
        raise ValueError("SMS text cannot be empty.")
    if not VECTORIZER_PATH.is_file() or not MODEL_PATH.is_file():
        raise FileNotFoundError(
            "Saved model files were not found. Run ml_practice/train_model.py first."
        )

    vectorizer = joblib.load(VECTORIZER_PATH)
    model = joblib.load(MODEL_PATH)
    return str(model.predict(vectorizer.transform([message]))[0])


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Predict spam or ham using the Marathi practice model."
    )
    parser.add_argument(
        "message",
        nargs="?",
        help="SMS text to classify; if omitted, the program prompts for it.",
    )
    args = parser.parse_args()
    message = (
        args.message
        if args.message is not None
        else input("Enter a Marathi SMS: ")
    )
    print(f"Predicted label: {predict_message(message)}")
    print("This is a small spam/ham prototype, not verified fraud detection.")


if __name__ == "__main__":
    main()
