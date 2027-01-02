"""Predict a dataset-style spam/ham label with the improved saved pipeline."""

from __future__ import annotations

import argparse
from pathlib import Path

import joblib


PIPELINE_PATH = (
    Path(__file__).resolve().parent
    / "saved_models"
    / "improved_sms_pipeline.joblib"
)


def predict_message(message: str) -> str:
    message = message.strip()
    if not message:
        raise ValueError("SMS text cannot be empty.")
    if not PIPELINE_PATH.is_file():
        raise FileNotFoundError(
            "Improved pipeline not found. Run ml_practice/compare_models.py first."
        )
    pipeline = joblib.load(PIPELINE_PATH)
    return str(pipeline.predict([message])[0])


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Predict spam or ham with the separately saved improved pipeline."
    )
    parser.add_argument(
        "message",
        nargs="?",
        help="SMS text to classify; prompts if omitted.",
    )
    args = parser.parse_args()
    message = (
        args.message
        if args.message is not None
        else input("Enter a Marathi SMS: ")
    )
    print(f"Predicted label: {predict_message(message)}")
    print("Dataset spam/ham label only; this does not verify fraud.")


if __name__ == "__main__":
    main()
