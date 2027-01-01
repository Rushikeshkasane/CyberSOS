
import pandas as pd
import joblib

from pathlib import Path
from sklearn.metrics import accuracy_score, confusion_matrix

# ==========================================
# 1. FILE PATHS
# ==========================================

DATA_PATH = Path("datasets/processed/combined_scam_dataset.csv")
MODEL_PATH = Path("ml/models/scam_detection_model.joblib")
VECTORIZER_PATH = Path("ml/models/scam_tfidf_vectorizer.joblib")

OUTPUT_DIR = Path("reports")
OUTPUT_DIR.mkdir(exist_ok=True)

print("Loading dataset and trained model...")

# ==========================================
# 2. LOAD DATA AND MODEL
# ==========================================

df = pd.read_csv(DATA_PATH)

model = joblib.load(MODEL_PATH)
vectorizer = joblib.load(VECTORIZER_PATH)

# Select only untouched test records
test_df = df[df["split"] == "test"].copy()

X_test = test_df["message"].fillna("").astype(str)
y_actual = test_df["label"].astype(int)

print("\nTotal test records:", len(test_df))

# ==========================================
# 3. MAKE PREDICTIONS
# ==========================================

X_test_tfidf = vectorizer.transform(X_test)

y_predicted = model.predict(X_test_tfidf)

test_df["predicted_label"] = y_predicted

# ==========================================
# 4. EVALUATION SUMMARY
# ==========================================

accuracy = accuracy_score(y_actual, y_predicted)

print("\n" + "=" * 55)
print("SCAM MODEL ERROR ANALYSIS")
print("=" * 55)

print("\nTest Accuracy:", round(accuracy * 100, 2), "%")

tn, fp, fn, tp = confusion_matrix(
    y_actual,
    y_predicted,
    labels=[0, 1]
).ravel()

print("\nConfusion Matrix Results:")
print("True Negatives  :", tn)
print("False Positives :", fp)
print("False Negatives :", fn)
print("True Positives  :", tp)

# ==========================================
# 5. IDENTIFY INCORRECT PREDICTIONS
# ==========================================

false_negatives = test_df[
    (test_df["label"] == 1) &
    (test_df["predicted_label"] == 0)
].copy()

false_positives = test_df[
    (test_df["label"] == 0) &
    (test_df["predicted_label"] == 1)
].copy()

print("\nTotal False Negatives:", len(false_negatives))
print("Total False Positives:", len(false_positives))

# ==========================================
# 6. LANGUAGE-WISE ERROR ANALYSIS
# ==========================================

print("\n" + "=" * 55)
print("LANGUAGE-WISE ERROR ANALYSIS")
print("=" * 55)

for language in ["English", "Hindi", "Hinglish"]:

    language_df = test_df[
        test_df["language"] == language
    ]

    fn = language_df[
        (language_df["label"] == 1) &
        (language_df["predicted_label"] == 0)
    ]

    fp = language_df[
        (language_df["label"] == 0) &
        (language_df["predicted_label"] == 1)
    ]

    print(f"\nLanguage: {language}")
    print("Total Records:", len(language_df))
    print("Missed Scams (FN):", len(fn))
    print("Incorrect Scam Alerts (FP):", len(fp))

# ==========================================
# 7. DISPLAY FALSE NEGATIVE EXAMPLES
# ==========================================

print("\n" + "=" * 55)
print("FALSE NEGATIVE EXAMPLES - MISSED SCAMS")
print("=" * 55)

for index, row in false_negatives.head(15).iterrows():

    print("\nMessage:", row["message"])
    print("Language:", row["language"])
    print("Scam Category:", row["scam_category"])

# ==========================================
# 8. DISPLAY FALSE POSITIVE EXAMPLES
# ==========================================

print("\n" + "=" * 55)
print("FALSE POSITIVE EXAMPLES - INCORRECT ALERTS")
print("=" * 55)

for index, row in false_positives.head(15).iterrows():

    print("\nMessage:", row["message"])
    print("Language:", row["language"])
    print("Category:", row["scam_category"])

# ==========================================
# 9. SAVE ERROR REPORT
# ==========================================

errors = pd.concat(
    [false_negatives, false_positives]
).copy()

errors["error_type"] = errors.apply(
    lambda row: (
        "False Negative"
        if row["label"] == 1
        else "False Positive"
    ),
    axis=1
)

output_path = OUTPUT_DIR / "scam_model_errors.csv"

errors.to_csv(output_path, index=False)

print("\n" + "=" * 55)
print("ERROR ANALYSIS COMPLETED")
print("=" * 55)

print("\nError records saved to:", output_path)
print("Total errors:", len(errors))
