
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

# --------------------------------
# 1. File paths
# --------------------------------

DATA_PATH = Path("datasets/processed/combined_scam_dataset.csv")
MODEL_DIR = Path("ml/models")

MODEL_DIR.mkdir(parents=True, exist_ok=True)

# --------------------------------
# 2. Load dataset
# --------------------------------

print("Loading scam dataset...")

df = pd.read_csv(DATA_PATH)

print("Dataset loaded:", df.shape)

# --------------------------------
# 3. Separate datasets
# --------------------------------

train_df = df[df["split"] == "train"]
val_df = df[df["split"] == "validation"]

X_train = train_df["message"]
y_train = train_df["label"]

X_val = val_df["message"]
y_val = val_df["label"]

print("\nTraining records:", len(X_train))
print("Validation records:", len(X_val))

# --------------------------------
# 4. TF-IDF vectorization
# --------------------------------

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

# --------------------------------
# 5. Train Logistic Regression
# --------------------------------

print("\nTraining Logistic Regression...")

model = LogisticRegression(
    max_iter=1000,
    class_weight="balanced",
    random_state=42
)

model.fit(X_train_tfidf, y_train)

print("Training completed!")

# --------------------------------
# 6. Validation prediction
# --------------------------------

print("\nEvaluating on validation data...")

y_pred = model.predict(X_val_tfidf)

accuracy = accuracy_score(y_val, y_pred)

print("\nValidation Accuracy:", round(accuracy * 100, 2), "%")

print("\nClassification Report:")
print(
    classification_report(
        y_val,
        y_pred,
        target_names=["Legitimate", "Scam"],
        zero_division=0
    )
)

print("\nConfusion Matrix:")
print(confusion_matrix(y_val, y_pred))

# --------------------------------
# 7. Save model and vectorizer
# --------------------------------

joblib.dump(
    model,
    MODEL_DIR / "scam_detection_model.joblib"
)

joblib.dump(
    vectorizer,
    MODEL_DIR / "scam_tfidf_vectorizer.joblib"
)

print("\nModel saved successfully!")
print("Model:", MODEL_DIR / "scam_detection_model.joblib")
print("Vectorizer:", MODEL_DIR / "scam_tfidf_vectorizer.joblib")
