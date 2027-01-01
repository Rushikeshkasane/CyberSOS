
import pandas as pd
import joblib

from pathlib import Path
from sklearn.model_selection import train_test_split
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import Pipeline
from sklearn.metrics import (
    accuracy_score,
    classification_report,
    confusion_matrix
)

# ==========================================
# 1. Define project paths
# ==========================================

BASE_DIR = Path(__file__).resolve().parent.parent

DATA_PATH = BASE_DIR / "datasets" / "processed" / "messages.csv"

MODEL_DIR = BASE_DIR / "ml" / "models"

MODEL_PATH = MODEL_DIR / "sms_spam_model.joblib"


# ==========================================
# 2. Load dataset
# ==========================================

print("\nLoading dataset...")

if not DATA_PATH.exists():
    raise FileNotFoundError(
        f"Dataset not found: {DATA_PATH}"
    )

df = pd.read_csv(DATA_PATH)

print("Dataset loaded successfully!")
print("Dataset shape:", df.shape)
print("Available columns:", df.columns.tolist())


# ==========================================
# 3. Validate dataset columns
# ==========================================

required_columns = ["message", "label"]

for column in required_columns:
    if column not in df.columns:
        raise ValueError(
            f"Required column '{column}' is missing."
        )


# ==========================================
# 4. Clean dataset
# ==========================================

df = df.dropna(subset=["message", "label"]).copy()

df["message"] = df["message"].astype(str).str.strip()

df = df[df["message"] != ""]

# Handle both string and numeric labels
if pd.api.types.is_numeric_dtype(df["label"]):
    df["label"] = pd.to_numeric(
        df["label"], errors="coerce"
    )
else:
    df["label"] = (
        df["label"]
        .astype(str)
        .str.lower()
        .str.strip()
        .map({
            "ham": 0,
            "spam": 1,
            "0": 0,
            "1": 1
        })
    )

df = df.dropna(subset=["label"]).copy()

# Verify labels are only 0 and 1
if not set(df["label"].unique()).issubset({0, 1, 0.0, 1.0}):
    raise ValueError(
        "Unexpected labels found. Expected 0 (ham) and 1 (spam)."
    )

df["label"] = df["label"].astype(int)

if df["label"].nunique() != 2:
    raise ValueError(
        "Dataset must contain both ham (0) and spam (1) messages."
    )

# Remove normalized duplicate messages before splitting so copies cannot
# appear in both the training and held-out sets. Exclude conflicting labels.
df["_dedupe_key"] = (
    df["message"]
    .str.lower()
    .str.replace(r"\s+", " ", regex=True)
    .str.strip()
)
label_counts = df.groupby("_dedupe_key")["label"].nunique()
conflicting_keys = label_counts[label_counts > 1].index
before_deduplication = len(df)
df = df[~df["_dedupe_key"].isin(conflicting_keys)]
df = df.drop_duplicates(subset=["_dedupe_key"]).drop(columns=["_dedupe_key"])

print(
    "Duplicate/conflicting messages removed:",
    before_deduplication - len(df)
)

if df["label"].nunique() != 2:
    raise ValueError(
        "After duplicate removal, the dataset must contain both ham and spam."
    )

print("\nCleaned dataset shape:", df.shape)

print("\nLabel distribution:")
print(df["label"].value_counts().rename(
    index={0: "Ham", 1: "Spam"}
))


# ==========================================
# 5. Separate features and labels
# ==========================================

X = df["message"]
y = df["label"]


# ==========================================
# 6. Split dataset
# ==========================================

X_train, X_test, y_train, y_test = train_test_split(
    X,
    y,
    test_size=0.20,
    random_state=42,
    stratify=y
)

print("\nTraining samples:", len(X_train))
print("Testing samples:", len(X_test))
print(
    "\nTraining class counts:",
    y_train.value_counts().rename(index={0: "Ham", 1: "Spam"}).to_dict()
)
print(
    "Held-out class counts:",
    y_test.value_counts().rename(index={0: "Ham", 1: "Spam"}).to_dict()
)


# ==========================================
# 7. Create ML pipeline
# ==========================================

model = Pipeline([
    (
        "tfidf",
        TfidfVectorizer(
            lowercase=True,
            stop_words="english",
            ngram_range=(1, 2)
        )
    ),
    (
        "classifier",
        LogisticRegression(
            max_iter=1000,
            class_weight="balanced"
        )
    )
])


# ==========================================
# 8. Train model
# ==========================================

print("\nTraining model...")

model.fit(X_train, y_train)

print("Model training completed!")


# ==========================================
# 9. Evaluate model
# ==========================================

predictions = model.predict(X_test)

accuracy = accuracy_score(y_test, predictions)

print("\n========== MODEL EVALUATION ==========")

print(f"\nAccuracy: {accuracy * 100:.2f}%")

print("\nClassification Report:")

print(
    classification_report(
        y_test,
        predictions,
        labels=[0, 1],
        target_names=["Ham", "Spam"],
        zero_division=0
    )
)

print("\nConfusion Matrix:")

print(
    confusion_matrix(
        y_test,
        predictions,
        labels=[0, 1]
    )
)


# ==========================================
# 10. Save trained model
# ==========================================

MODEL_DIR.mkdir(parents=True, exist_ok=True)

joblib.dump(model, MODEL_PATH)

print("\n========== MODEL SAVED ==========")

print("Model location:", MODEL_PATH)

print("\nTraining process completed successfully!")
