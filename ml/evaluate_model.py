
import pandas as pd
import joblib

from pathlib import Path
from sklearn.model_selection import train_test_split
from sklearn.metrics import (
    accuracy_score,
    classification_report,
    confusion_matrix,
    ConfusionMatrixDisplay
)

import matplotlib.pyplot as plt


# =====================================
# 1. Project paths
# =====================================

BASE_DIR = Path(__file__).resolve().parent.parent

DATA_PATH = BASE_DIR / "datasets" / "processed" / "messages.csv"

MODEL_PATH = BASE_DIR / "ml" / "models" / "sms_spam_model.joblib"

OUTPUT_DIR = BASE_DIR / "ml" / "evaluation"

OUTPUT_DIR.mkdir(parents=True, exist_ok=True)


# =====================================
# 2. Load dataset and model
# =====================================

print("\nLoading dataset and trained model...")

df = pd.read_csv(DATA_PATH)

model = joblib.load(MODEL_PATH)

df = df.dropna(subset=["message", "label"]).copy()

df["message"] = df["message"].astype(str)

# Support text and numeric labels
if pd.api.types.is_numeric_dtype(df["label"]):
    df["label"] = pd.to_numeric(df["label"], errors="coerce")
else:
    df["label"] = (
        df["label"].astype(str).str.lower().str.strip()
        .map({"ham": 0, "spam": 1})
    )

df = df.dropna(subset=["label"]).copy()
df["label"] = df["label"].astype(int)

if set(df["label"].unique()) != {0, 1}:
    raise ValueError("Expected both labels: 0 (Ham), 1 (Spam)")


# =====================================
# 3. Prepare test data
# =====================================

X = df["message"]
y = df["label"]

X_train, X_test, y_train, y_test = train_test_split(
    X,
    y,
    test_size=0.20,
    random_state=42,
    stratify=y
)


# =====================================
# 4. Generate predictions
# =====================================

print("\nEvaluating model...")

predictions = model.predict(X_test)


# =====================================
# 5. Calculate metrics
# =====================================

accuracy = accuracy_score(y_test, predictions)

print("\n========== MODEL PERFORMANCE ==========")

print(f"Accuracy: {accuracy * 100:.2f}%")

print("\nClassification Report:")

report = classification_report(
    y_test,
    predictions,
    labels=[0, 1],
    target_names=["Ham", "Spam"],
    zero_division=0
)

print(report)


# =====================================
# 6. Confusion Matrix
# =====================================

cm = confusion_matrix(
    y_test,
    predictions,
    labels=[0, 1]
)

print("\nConfusion Matrix:")
print(cm)

tn, fp, fn, tp = cm.ravel()

print("\n========== ERROR ANALYSIS ==========")

print("True Negatives:", tn)
print("False Positives:", fp)
print("False Negatives:", fn)
print("True Positives:", tp)


# =====================================
# 7. Save confusion matrix image
# =====================================

display = ConfusionMatrixDisplay(
    confusion_matrix=cm,
    display_labels=["Ham", "Spam"]
)

display.plot(values_format="d")

plt.title("SMS Spam Classification")
plt.tight_layout()

image_path = OUTPUT_DIR / "confusion_matrix.png"

plt.savefig(image_path)

plt.close()

print("\nConfusion matrix saved:", image_path)


# =====================================
# 8. Save evaluation report
# =====================================

report_path = OUTPUT_DIR / "evaluation_report.txt"

with open(report_path, "w", encoding="utf-8") as file:

    file.write("SMS SPAM MODEL EVALUATION\n\n")

    file.write(f"Accuracy: {accuracy * 100:.2f}%\n\n")

    file.write(report)

    file.write("\nConfusion Matrix:\n")

    file.write(str(cm))

    file.write("\n\nError Analysis:\n")

    file.write(f"True Negatives: {tn}\n")
    file.write(f"False Positives: {fp}\n")
    file.write(f"False Negatives: {fn}\n")
    file.write(f"True Positives: {tp}\n")


print("\nEvaluation report saved:", report_path)

print("\nEvaluation completed successfully!")
