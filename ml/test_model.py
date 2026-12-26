
import joblib
from pathlib import Path

# 1. Load trained model
BASE_DIR = Path(__file__).resolve().parent.parent

MODEL_PATH = BASE_DIR / "ml" / "models" / "sms_spam_model.joblib"

if not MODEL_PATH.exists():
    raise FileNotFoundError(
        "Trained model not found. Train the model first."
    )

model = joblib.load(MODEL_PATH)

print("SMS Classification Model Loaded Successfully!")


# 2. Function to predict SMS
def predict_message(message):

    prediction = model.predict([message])[0]

    probabilities = model.predict_proba([message])[0]

    confidence = max(probabilities) * 100

    if prediction == 1:
        result = "SPAM"
    else:
        result = "HAM"

    print("\nMessage:", message)
    print("Prediction:", result)
    print(f"Model confidence: {confidence:.2f}%")

    print("--------------------------------")


# 3. Test messages
test_messages = [
    "Hey, are you coming to college tomorrow?",
    "Congratulations! You won a free prize. Claim your reward now!",
    "Your bank account requires immediate KYC verification. Click this link.",
    "I will call you after completing my work.",
    "URGENT! You have won a cash reward. Call now!"
]


# 4. Run predictions
print("\n========== SMS PREDICTIONS ==========")

for message in test_messages:
    predict_message(message)
