"""Use the separately trained 100-row synthetic dataset pipeline."""

from __future__ import annotations

import argparse
from pathlib import Path

import joblib


PIPELINE_PATH = (
    Path(__file__).resolve().parent
    / "saved_models"
    / "sms_pipeline_100.joblib"
)


def predict_message(message: str) -> str:
    message = message.strip()
    if not message:
        raise ValueError("SMS text cannot be empty.")
    if not PIPELINE_PATH.is_file():
        raise FileNotFoundError(
            "The 100-row pipeline is missing. Run compare_models.py with "
            "marathi_sms_100.csv first."
        )
    pipeline = joblib.load(PIPELINE_PATH)
    return str(pipeline.predict([message])[0])


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Predict spam or ham with the separate 100-row practice pipeline."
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
    print(
        "Experimental synthetic-dataset spam/ham prediction; "
        "not verified fraud detection."
    )


if __name__ == "__main__":
    main()
