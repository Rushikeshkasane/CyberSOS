"""Predict ham or spam with the separately trained advanced pipeline."""

from __future__ import annotations

import argparse
from pathlib import Path

import joblib


MODEL_PATH = (
    Path(__file__).resolve().parent
    / "saved_models"
    / "sms_advanced_pipeline.joblib"
)


def predict_message(message: str, model_path: Path = MODEL_PATH) -> str:
    message = message.strip()
    if not message:
        raise ValueError("SMS text cannot be empty.")
    if not model_path.is_file():
        raise FileNotFoundError(
            f"Advanced model not found: {model_path}. "
            "Run ml_practice/train_advanced.py first."
        )
    pipeline = joblib.load(model_path)
    return str(pipeline.predict([message])[0])


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Classify one Marathi SMS with the advanced spam/ham pipeline."
    )
    parser.add_argument(
        "message",
        nargs="?",
        help="SMS text to classify; prompts if omitted.",
    )
    parser.add_argument(
        "--model",
        type=Path,
        default=MODEL_PATH,
        help="Pipeline path (defaults to the original advanced model).",
    )
    args = parser.parse_args()
    message = (
        args.message
        if args.message is not None
        else input("Enter a Marathi SMS: ")
    )
    print(f"Predicted label: {predict_message(message, args.model)}")
    print(
        "Experimental spam/ham label only; this does not verify scam or fraud."
    )


if __name__ == "__main__":
    main()
