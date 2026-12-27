
import pandas as pd
import joblib

from pathlib import Path
from sklearn.metrics import (
    accuracy_score,
    classification_report,
    confusion_matrix
)

# Paths
DATASET_PATH = Path(
    "datasets/processed/combined_scam_dataset_3class.csv"
)

MODEL_PATH = Path("ml/models/three_class_model.joblib")

VECTORIZER_PATH = Path(
    "ml/models/three_class_tfidf_vectorizer.joblib"
)

CLASS_NAMES = [
    "Legitimate",
    "General Spam",
    "Scam / Fraud"
]

print("Loading test dataset...")

df = pd.read_csv(DATASET_PATH)

# Select only test records
test_df = df[df["split"] == "test"].copy()

X_test = test_df["message"].fillna("").astype(str)
y_test = test_df["class_3"]

print("Test records:", len(test_df))

# Load trained model
print("\nLoading trained model...")

model = joblib.load(MODEL_PATH)
vectorizer = joblib.load(VECTORIZER_PATH)

# Transform test messages
print("\nApplying TF-IDF...")

X_test_tfidf = vectorizer.transform(X_test)

# Predict
print("\nPredicting test messages...")

y_pred = model.predict(X_test_tfidf)

# Evaluation
accuracy = accuracy_score(y_test, y_pred)

print("\n" + "=" * 55)
print("THREE-CLASS MODEL - FINAL TEST RESULTS")
print("=" * 55)

print("\nTest Accuracy: {:.2f}%".format(
    accuracy * 100
))

print("\nClassification Report:")

report = classification_report(
    y_test,
    y_pred,
    labels=[0, 1, 2],
    target_names=CLASS_NAMES,
    zero_division=0
)

print(report)

print("\nConfusion Matrix:")

matrix = confusion_matrix(
    y_test,
    y_pred,
    labels=[0, 1, 2]
)

print(matrix)

# Save predictions separately
test_df["predicted_class"] = y_pred

test_df["predicted_class_name"] = test_df[
    "predicted_class"
].map({
    0: "Legitimate",
    1: "General Spam",
    2: "Scam / Fraud"
})

test_df["prediction_correct"] = (
    test_df["class_3"] == test_df["predicted_class"]
)

output_path = Path(
    "reports/three_class_test_predictions.csv"
)

output_path.parent.mkdir(parents=True, exist_ok=True)

test_df.to_csv(output_path, index=False)

print("\nPredictions saved:", output_path)
print("\nFinal test evaluation completed!")
