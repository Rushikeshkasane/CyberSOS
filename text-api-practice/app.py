import logging
from pathlib import Path

import joblib
from flask import Flask, jsonify, render_template, request


app = Flask(__name__)
MODEL_PATH = Path(__file__).resolve().parent / "movie_review_pipeline.joblib"


def load_pipeline():
    if not MODEL_PATH.is_file():
        app.logger.error(
            "Movie-review pipeline is missing. Place the trusted export at %s",
            MODEL_PATH,
        )
        return None

    try:
        pipeline = joblib.load(MODEL_PATH)
    except Exception:
        app.logger.exception("Could not load movie-review pipeline from %s", MODEL_PATH)
        return None

    if not callable(getattr(pipeline, "predict", None)):
        app.logger.error("Movie-review pipeline has no callable predict() method.")
        return None

    app.logger.info("Loaded movie-review pipeline from %s", MODEL_PATH)
    return pipeline


# Only load trusted joblib files: loading a joblib artifact can execute code.
model = load_pipeline()


@app.route("/", methods=["GET"])
def index():
    return render_template("index.html")


@app.route("/predict", methods=["POST"])
def predict():
    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        return jsonify({"error": "Expected a JSON object with a text field."}), 400

    text = data.get("text")
    if not isinstance(text, str) or not text.strip():
        return jsonify({"error": "Please enter a non-empty review."}), 400

    if model is None:
        return jsonify({
            "error": (
                "The movie-review model is unavailable. Place the trusted "
                f"pipeline at {MODEL_PATH} and restart the app."
            )
        }), 503

    try:
        sentiment = str(model.predict([text.strip()])[0])
    except Exception:
        app.logger.exception("Movie-review prediction failed.")
        return jsonify({"error": "Prediction failed. Check the server log."}), 500

    return jsonify({"sentiment": sentiment})


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO)
    app.run(host="127.0.0.1", port=5001, debug=False)
