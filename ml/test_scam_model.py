
import pandas as pd
import joblib

from pathlib import Path
from sklearn.metrics import (
    accuracy_score,
    classification_report,
    confusion_matrix
)

# --------------------------------
# 1. Load files
# --------------------------------

DATA_PATH = Path("datasets/processed/combined_scam_dataset.csv")
MODEL_PATH = Path("ml/models/scam_detection_model.joblib")
VECTORIZER_PATH = Path("ml/models/scam_tfidf_vectorizer.joblib")

print("Loading dataset and trained model...")

df = pd.read_csv(DATA_PATH)

model = joblib.load(MODEL_PATH)
vectorizer = joblib.load(VECTORIZER_PATH)

# --------------------------------
# 2. Select test dataset
# --------------------------------

test_df = df[df["split"] == "test"].copy()

X_test = test_df["message"]
y_test = test_df["label"]

print("\nTest records:", len(test_df))

# --------------------------------
# 3. Transform test messages
# --------------------------------

X_test_tfidf = vectorizer.transform(X_test)

# --------------------------------
# 4. Make predictions
# --------------------------------

y_pred = model.predict(X_test_tfidf)

# --------------------------------
# 5. Overall evaluation
# --------------------------------

print("\n" + "=" * 50)
print("FINAL TEST EVALUATION")
print("=" * 50)

accuracy = accuracy_score(y_test, y_pred)

print("\nTest Accuracy:", round(accuracy * 100, 2), "%")

print("\nClassification Report:")

print(
    classification_report(
        y_test,
        y_pred,
        labels=[0, 1],
        target_names=["Legitimate", "Scam"],
        zero_division=0
    )
)

print("\nConfusion Matrix:")
print(confusion_matrix(y_test, y_pred, labels=[0, 1]))

# --------------------------------
# 6. Language-wise evaluation
# --------------------------------

print("\n" + "=" * 50)
print("LANGUAGE-WISE EVALUATION")
print("=" * 50)

for language in ["English", "Hindi", "Hinglish"]:

    language_df = test_df[test_df["language"] == language]

    if len(language_df) == 0:
        continue

    indices = language_df.index

    language_actual = df.loc[indices, "label"]
    language_predicted = model.predict(
        vectorizer.transform(language_df["message"])
    )

    print(f"\nLanguage: {language}")
    print("Records:", len(language_df))

    print(
        "Accuracy:",
        round(
            accuracy_score(language_actual, language_predicted) * 100,
            2
        ),
        "%"
    )

    print(
        classification_report(
            language_actual,
            language_predicted,
            labels=[0, 1],
            target_names=["Legitimate", "Scam"],
            zero_division=0
        )
    )

print("\nFinal testing completed.")
