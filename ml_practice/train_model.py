"""Train a small standalone Marathi SMS spam/ham prototype."""

from __future__ import annotations

import math
from pathlib import Path

import joblib
import pandas as pd
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.metrics import accuracy_score, classification_report, confusion_matrix
from sklearn.model_selection import train_test_split
from sklearn.naive_bayes import MultinomialNB


PROJECT_ROOT = Path(__file__).resolve().parents[1]
DATASET_PATH = PROJECT_ROOT / "datasets" / "raw" / "marathi_sms_test_small.csv"
MODEL_DIR = Path(__file__).resolve().parent / "saved_models"
TEXT_COLUMN = "text"
LABEL_COLUMN = "label"
LABEL_ORDER = ["ham", "spam"]
TEST_SIZE = 0.25
RANDOM_STATE = 42


def main() -> None:
    if not DATASET_PATH.is_file():
        raise FileNotFoundError(f"Dataset not found: {DATASET_PATH}")

    dataset = pd.read_csv(DATASET_PATH, encoding="utf-8-sig")
    print("First five rows:")
    print(dataset.head())
    print(f"\nDataset dimensions: {dataset.shape}")
    print(f"Columns: {dataset.columns.tolist()}")
    print(f"Missing values by column:\n{dataset.isna().sum()}")

    required_columns = {TEXT_COLUMN, LABEL_COLUMN}
    missing_columns = required_columns.difference(dataset.columns)
    if missing_columns:
        raise ValueError(
            "The CSV must contain the inspected text and label columns; "
            f"missing: {sorted(missing_columns)}"
        )

    dataset = dataset.dropna(subset=[TEXT_COLUMN, LABEL_COLUMN]).copy()
    dataset[TEXT_COLUMN] = dataset[TEXT_COLUMN].astype(str).str.strip()
    dataset[LABEL_COLUMN] = (
        dataset[LABEL_COLUMN].astype(str).str.strip().str.casefold()
    )
    dataset = dataset[dataset[TEXT_COLUMN] != ""]

    unexpected_labels = sorted(set(dataset[LABEL_COLUMN]) - set(LABEL_ORDER))
    if unexpected_labels:
        raise ValueError(f"Unexpected labels in dataset: {unexpected_labels}")
    if dataset.empty:
        raise ValueError("No non-empty SMS messages with labels are available.")

    print("\nLabel distribution:")
    print(dataset[LABEL_COLUMN].value_counts().reindex(LABEL_ORDER, fill_value=0))

    texts = dataset[TEXT_COLUMN]
    labels = dataset[LABEL_COLUMN]
    class_count = labels.nunique()
    test_count = math.ceil(len(dataset) * TEST_SIZE)
    train_count = len(dataset) - test_count
    stratify_labels = (
        labels
        if labels.value_counts().min() >= 2
        and test_count >= class_count
        and train_count >= class_count
        else None
    )
    if stratify_labels is None:
        print(
            "Warning: stratified splitting is not feasible; "
            "using an unstratified split."
        )
    else:
        print("Using a stratified train/test split.")

    x_train, x_test, y_train, y_test = train_test_split(
        texts,
        labels,
        test_size=TEST_SIZE,
        random_state=RANDOM_STATE,
        stratify=stratify_labels,
    )

    vectorizer = TfidfVectorizer(
        analyzer="char",
        ngram_range=(2, 5),
        min_df=1,
        sublinear_tf=True,
    )
    x_train_tfidf = vectorizer.fit_transform(x_train)
    x_test_tfidf = vectorizer.transform(x_test)

    model = MultinomialNB()
    model.fit(x_train_tfidf, y_train)
    predictions = model.predict(x_test_tfidf)

    print(f"\nTraining messages: {len(x_train)}")
    print(f"Testing messages: {len(x_test)}")
    print(f"Accuracy: {accuracy_score(y_test, predictions):.2%}")
    print("Confusion matrix (rows=actual ham/spam, columns=predicted ham/spam):")
    print(confusion_matrix(y_test, predictions, labels=LABEL_ORDER))
    print("Classification report:")
    print(
        classification_report(
            y_test,
            predictions,
            labels=LABEL_ORDER,
            target_names=LABEL_ORDER,
            zero_division=0,
        )
    )

    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    vectorizer_path = MODEL_DIR / "tfidf_vectorizer.joblib"
    model_path = MODEL_DIR / "multinomial_nb_model.joblib"
    joblib.dump(vectorizer, vectorizer_path)
    joblib.dump(model, model_path)
    print(f"Saved TF-IDF vectorizer: {vectorizer_path}")
    print(f"Saved Naive Bayes model: {model_path}")
    print(
        "\nPrototype only: these small-dataset metrics are not reliable estimates "
        "of real-world scam or fraud detection."
    )


if __name__ == "__main__":
    main()
