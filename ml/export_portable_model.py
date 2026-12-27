import json
from pathlib import Path

import joblib

ROOT = Path(__file__).resolve().parent.parent
MODEL_DIR = ROOT / "ml" / "models"

model = joblib.load(MODEL_DIR / "three_class_model.joblib")
vectorizer = joblib.load(
    MODEL_DIR / "three_class_tfidf_vectorizer.joblib"
)

params = vectorizer.get_params()

portable = {
    "vocabulary": {
        word: int(index)
        for word, index in vectorizer.vocabulary_.items()
    },
    "idf": vectorizer.idf_.tolist(),
    "coefficients": model.coef_.tolist(),
    "intercepts": model.intercept_.tolist(),
    "classes": model.classes_.tolist(),
    "ngram_range": list(params["ngram_range"]),
    "lowercase": params["lowercase"],
    "sublinear_tf": params["sublinear_tf"],
    "token_pattern": params["token_pattern"],
    "norm": params["norm"],
    "use_idf": params["use_idf"],
    "binary": params["binary"],
    "strip_accents": params["strip_accents"],
    "stop_words": vectorizer.get_stop_words(),
}

if portable["stop_words"] is not None:
    portable["stop_words"] = sorted(portable["stop_words"])

output = MODEL_DIR / "three_class_portable.json"

with output.open("w", encoding="utf-8") as file:
    json.dump(portable, file, ensure_ascii=False)

print("Exported:", output)