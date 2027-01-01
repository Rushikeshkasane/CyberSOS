
import pandas as pd
import joblib

from pathlib import Path
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (
    accuracy_score,
    classification_report,
    confusion_matrix
)

# File paths
DATASET_PATH = Path(
    "datasets/processed/combined_scam_dataset_3class.csv"
)

MODEL_DIR = Path("ml/models")
MODEL_DIR.mkdir(parents=True, exist_ok=True)

MODEL_PATH = MODEL_DIR / "three_class_model.joblib"
VECTORIZER_PATH = MODEL_DIR / "three_class_tfidf_vectorizer.joblib"

# Class names
CLASS_NAMES = [
    "Legitimate",
    "General Spam",
    "Scam / Fraud"
]

print("Loading three-class dataset...")

df = pd.read_csv(DATASET_PATH)

# Separate training and validation data
train_df = df[df["split"] == "train"].copy()
val_df = df[df["split"] == "validation"].copy()

X_train = train_df["message"].fillna("").astype(str)
y_train = train_df["class_3"]

X_val = val_df["message"].fillna("").astype(str)
y_val = val_df["class_3"]

print("\nDataset loaded!")
print("Training records:", len(train_df))
print("Validation records:", len(val_df))

# TF-IDF feature extraction
print("\nApplying TF-IDF...")

vectorizer = TfidfVectorizer(
    lowercase=True,
    ngram_range=(1, 2),
    max_features=50000,
    sublinear_tf=True
)

X_train_tfidf = vectorizer.fit_transform(X_train)
X_val_tfidf = vectorizer.transform(X_val)

print("Training feature shape:", X_train_tfidf.shape)
print("Validation feature shape:", X_val_tfidf.shape)

# Train Logistic Regression
print("\nTraining three-class Logistic Regression model...")

model = LogisticRegression(
    max_iter=1000,
    class_weight="balanced",
    random_state=42
)

model.fit(X_train_tfidf, y_train)

print("Training completed!")

# Validation evaluation
print("\nEvaluating on validation data...")

y_pred = model.predict(X_val_tfidf)

accuracy = accuracy_score(y_val, y_pred)

print("\nValidation Accuracy: {:.2f}%".format(
    accuracy * 100
))

print("\nClassification Report:")

print(
    classification_report(
        y_val,
        y_pred,
        labels=[0, 1, 2],
        target_names=CLASS_NAMES,
        zero_division=0
    )
)

print("\nConfusion Matrix:")
print(
    confusion_matrix(
        y_val,
        y_pred,
        labels=[0, 1, 2]
    )
)

# Save model and vectorizer
joblib.dump(model, MODEL_PATH)
joblib.dump(vectorizer, VECTORIZER_PATH)

print("\nModel saved:", MODEL_PATH)
print("Vectorizer saved:", VECTORIZER_PATH)

print("\nThree-class training completed successfully!")
print("Original test dataset was not used.")
