
from flask import Flask, jsonify, request
import joblib
from pathlib import Path

app = Flask(__name__)

# Project root directory
BASE_DIR = Path(__file__).resolve().parent.parent

# Model paths
MODEL_PATH = BASE_DIR / "ml" / "models" / "three_class_model.joblib"
VECTORIZER_PATH = BASE_DIR / "ml" / "models" / "three_class_tfidf_vectorizer.joblib"

# Load trained model and vectorizer
model = joblib.load(MODEL_PATH)
vectorizer = joblib.load(VECTORIZER_PATH)

# Class names
CLASS_NAMES = {
    0: "Legitimate",
    1: "General Spam",
    2: "Scam / Fraud"
}


@app.route("/")
def home():
    return jsonify({
        "message": "CyberSOS Backend is running"
    })


@app.route("/api/predict-scam", methods=["POST"])
def predict_scam():

    # Get JSON data
    data = request.get_json(silent=True)

    if not data or "message" not in data:
        return jsonify({
            "error": "Message field is required"
        }), 400

    message = data["message"]

    if not isinstance(message, str) or not message.strip():
        return jsonify({
            "error": "Message must be a non-empty string"
        }), 400

    # Convert message into TF-IDF features
    features = vectorizer.transform([message])

    # Predict category
    prediction = int(model.predict(features)[0])

    # Get model scores
    probabilities = model.predict_proba(features)[0]

    scores = {
        CLASS_NAMES[int(class_id)]: round(float(score) * 100, 2)
        for class_id, score in zip(model.classes_, probabilities)
    }

    return jsonify({
        "message": message,
        "predicted_class": prediction,
        "predicted_category": CLASS_NAMES[prediction],
        "model_scores": scores
    })

@app.route("/api/predict-scam/batch", methods=["POST"])
def predict_scam_batch():

    data = request.get_json(silent=True)

    if not data or "messages" not in data:
        return jsonify({
            "error": "Messages field is required"
        }), 400

    messages = data["messages"]

    if not isinstance(messages, list) or len(messages) == 0:
        return jsonify({
            "error": "Messages must be a non-empty list"
        }), 400

    if not all(isinstance(msg, str) and msg.strip() for msg in messages):
        return jsonify({
            "error": "Every message must be a non-empty string"
        }), 400

    if len(messages) > 100:
        return jsonify({
            "error": "Maximum 100 messages allowed per request"
        }), 400

    features = vectorizer.transform(messages)

    predictions = model.predict(features)
    probabilities = model.predict_proba(features)

    results = []

    for message, prediction, scores in zip(
        messages, predictions, probabilities
    ):

        prediction = int(prediction)

        model_scores = {
            CLASS_NAMES[int(class_id)]: round(float(score) * 100, 2)
            for class_id, score in zip(model.classes_, scores)
        }

        results.append({
            "message": message,
            "predicted_class": prediction,
            "predicted_category": CLASS_NAMES[prediction],
            "model_scores": model_scores
        })

    return jsonify({
        "total_messages": len(results),
        "results": results
    })



if __name__ == "__main__":
    app.run(debug=True)
