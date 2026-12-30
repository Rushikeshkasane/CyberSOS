
import joblib
from pathlib import Path

MODEL_PATH = Path("ml/models/three_class_model.joblib")
VECTORIZER_PATH = Path(
    "ml/models/three_class_tfidf_vectorizer.joblib"
)

CLASS_NAMES = {
    0: "Legitimate",
    1: "General Spam",
    2: "Scam / Fraud"
}

print("Loading CyberSOS SMS Detection Model...")

model = joblib.load(MODEL_PATH)
vectorizer = joblib.load(VECTORIZER_PATH)

print("Model loaded successfully!")
print("\nCyberSOS SMS Detection")
print("Type 'exit' to close the program.")

while True:

    message = input("\nEnter SMS message: ").strip()

    if message.lower() == "exit":
        print("Closing prediction tool...")
        break

    if not message:
        print("Please enter a valid message.")
        continue

    # Convert message into TF-IDF features
    features = vectorizer.transform([message])

    # Predict class
    prediction = model.predict(features)[0]

    # Get class scores
    probabilities = model.predict_proba(features)[0]

    print("\n" + "=" * 40)
    print("CYBERSOS DETECTION RESULT")
    print("=" * 40)

    print("Predicted Category:", CLASS_NAMES[prediction])

    print("\nModel scores:")

    for class_id, score in zip(model.classes_, probabilities):

        print(
            f"{CLASS_NAMES[class_id]}: {score * 100:.2f}%"
        )

    print("=" * 40)
