import re
from pathlib import Path

import joblib
import pandas as pd


BASE_DIR = Path(__file__).resolve().parent.parent
MODEL_PATH = BASE_DIR / "ml" / "models" / "sms_spam_model.joblib"
DATA_PATH = BASE_DIR / "datasets" / "processed" / "messages.csv"

SMOKE_MESSAGES = (
    "I will meet you at the public library at 4 pm. Please bring the blue folder.",
    "ALERT: Your bank account is locked. Send your one-time code to restore access today.",
)


def _normalized(text: str) -> str:
    return re.sub(r"\s+", " ", text.casefold()).strip()


def main() -> None:
    if not MODEL_PATH.is_file():
        raise FileNotFoundError(f"Trained model not found: {MODEL_PATH}")

    model = joblib.load(MODEL_PATH)
    if not callable(getattr(model, "predict", None)):
        raise TypeError("Saved model does not provide predict().")
    if not callable(getattr(model, "predict_proba", None)):
        raise TypeError("Saved model does not provide predict_proba().")

    if DATA_PATH.is_file():
        training_messages = {
            _normalized(str(message))
            for message in pd.read_csv(DATA_PATH)["message"].dropna()
        }
        duplicates = [
            text for text in SMOKE_MESSAGES if _normalized(text) in training_messages
        ]
        if duplicates:
            raise ValueError(
                "Smoke-test messages occur in the labeled corpus; replace them "
                "before treating these predictions as unseen examples."
            )
        print("Smoke messages are absent from the labeled corpus.")
    else:
        print(
            "Unseen status cannot be verified because the labeled corpus is absent."
        )

    predictions = model.predict(list(SMOKE_MESSAGES))
    probabilities = model.predict_proba(list(SMOKE_MESSAGES))
    classes = list(model.classes_)

    for text, prediction, row in zip(SMOKE_MESSAGES, predictions, probabilities):
        prediction_index = classes.index(prediction)
        label = "spam" if int(prediction) == 1 else "ham"
        print(f"\nMessage: {text}")
        print(f"Prediction: {label} (class {int(prediction)})")
        print(f"Estimated model confidence: {float(row[prediction_index]):.1%}")


if __name__ == "__main__":
    main()
