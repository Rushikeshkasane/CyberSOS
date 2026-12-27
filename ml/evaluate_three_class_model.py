
import pandas as pd
import joblib

from pathlib import Path
from sklearn.metrics import (
    accuracy_score,
    classification_report,
    confusion_matrix
)

BASE_DIR = Path(__file__).resolve().parent.parent

DATASET_PATH = BASE_DIR / "datasets/processed/combined_scam_dataset_3class.csv"
MODEL_PATH = BASE_DIR / "ml/models/three_class_model.joblib"
VECTORIZER_PATH = BASE_DIR / "ml/models/three_class_tfidf_vectorizer.joblib"

CLASS_NAMES = [
    "Legitimate",
    "General Spam",
    "Scam / Fraud"
]

print("Loading test dataset...")

df = pd.read_csv(DATASET_PATH)

test_df = df[df["split"] == "test"].copy()

X_test = test_df["message"].fillna("").astype(str)
y_test = test_df["class_3"]

print("Test records:", len(test_df))

print("\nLoading saved model...")

model = joblib.load(MODEL_PATH)
vectorizer = joblib.load(VECTORIZER_PATH)

X_test_tfidf = vectorizer.transform(X_test)

print("\nEvaluating model on untouched test data...")

y_pred = model.predict(X_test_tfidf)

accuracy = accuracy_score(y_test, y_pred)

print("\nTest Accuracy: {:.2f}%".format(accuracy * 100))

print("\nClassification Report:")

print(
    classification_report(
        y_test,
        y_pred,
        labels=[0, 1, 2],
        target_names=CLASS_NAMES,
        zero_division=0
    )
)

print("\nConfusion Matrix:")

print(
    confusion_matrix(
        y_test,
        y_pred,
        labels=[0, 1, 2]
    )
)

print("\nTest evaluation completed.")

