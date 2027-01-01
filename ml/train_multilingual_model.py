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

BASE_DIR = Path(__file__).resolve().parent.parent

DATASET_PATH = (
    BASE_DIR / "datasets/processed/"
    "combined_scam_dataset_3class_experimental.csv"
)

MODEL_DIR = BASE_DIR / "ml/models"
MODEL_DIR.mkdir(parents=True, exist_ok=True)

MODEL_PATH = MODEL_DIR / "three_class_multilingual_experimental_model.joblib"
VECTORIZER_PATH = MODEL_DIR / "three_class_multilingual_experimental_vectorizer.joblib"

CLASS_NAMES = [
    "Legitimate",
    "General Spam",
    "Scam / Fraud"
]

print("Loading experimental multilingual dataset...")

df = pd.read_csv(DATASET_PATH)

train_df = df[df["split"] == "train"].copy()
val_df = df[df["split"] == "validation"].copy()

if train_df.empty or val_df.empty:
    raise ValueError("Training or validation dataset is empty.")

X_train = train_df["message"].fillna("").astype(str)
y_train = train_df["class_3"].astype(int)

X_val = val_df["message"].fillna("").astype(str)
y_val = val_df["class_3"].astype(int)

print("\nTraining records:", len(train_df))
print("Validation records:", len(val_df))

print("\nTraining language distribution:")
print(train_df["language"].value_counts())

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

print("\nTraining experimental multilingual model...")

model = LogisticRegression(
    max_iter=1000,
    class_weight="balanced",
    random_state=42
)

model.fit(X_train_tfidf, y_train)

print("Training completed!")

print("\nOverall validation evaluation...")

y_pred = model.predict(X_val_tfidf)

print(
    "\nValidation Accuracy: {:.2f}%".format(
        accuracy_score(y_val, y_pred) * 100
    )
)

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
print(confusion_matrix(y_val, y_pred, labels=[0, 1, 2]))

print("\nValidation results by language:")

for language in sorted(val_df["language"].dropna().unique()):
    indices = val_df.index[val_df["language"] == language].tolist()
    positions = val_df.index.get_indexer(indices)

    language_y = y_val.iloc[positions]
    language_pred = model.predict(X_val_tfidf[positions])

    print(f"\nLanguage: {language}")
    print(
        classification_report(
            language_y,
            language_pred,
            labels=[0, 1, 2],
            target_names=CLASS_NAMES,
            zero_division=0
        )
    )

if "Marathi" not in set(val_df["language"].dropna()):
    print(
        "\nWARNING: No Marathi validation examples exist. "
        "Marathi detection performance has NOT been evaluated."
    )

joblib.dump(model, MODEL_PATH)
joblib.dump(vectorizer, VECTORIZER_PATH)

print("\nExperimental model saved:", MODEL_PATH)
print("Experimental vectorizer saved:", VECTORIZER_PATH)

print("\nExisting production model was not modified.")
