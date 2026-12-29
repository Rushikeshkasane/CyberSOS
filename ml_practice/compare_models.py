"""Compare leakage-safe spam/ham pipelines on the small Marathi practice set."""

from __future__ import annotations

import argparse
import math
import json
from pathlib import Path
from typing import Any

import joblib
import pandas as pd
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.metrics import (
    accuracy_score,
    confusion_matrix,
    f1_score,
    make_scorer,
    precision_score,
    recall_score,
)
from sklearn.model_selection import (
    GridSearchCV,
    StratifiedKFold,
    cross_val_predict,
    train_test_split,
)
from sklearn.naive_bayes import MultinomialNB
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import FeatureUnion, Pipeline
from sklearn.svm import LinearSVC


PROJECT_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_DATASET_PATH = PROJECT_ROOT / "datasets" / "raw" / "marathi_sms_test_small.csv"
MODEL_DIR = Path(__file__).resolve().parent / "saved_models"
DEFAULT_MODEL_PATH = MODEL_DIR / "improved_sms_pipeline.joblib"
BASELINE_VECTORIZER_PATH = MODEL_DIR / "tfidf_vectorizer.joblib"
BASELINE_MODEL_PATH = MODEL_DIR / "multinomial_nb_model.joblib"
TEXT_COLUMN = "text"
LABEL_COLUMN = "label"
LABEL_ORDER = ["ham", "spam"]
TEST_SIZE = 0.25
RANDOM_STATE = 42
N_SPLITS = 3

MANUAL_MESSAGES = [
    (
        "genuine",
        "आज आमच्या गल्लीतल्या वाचनालयात नवीन पुस्तकं आली.",
    ),
    (
        "genuine",
        "ताई, परतताना छत्री घेऊन ये; बाहेर पाऊस सुरू आहे.",
    ),
    (
        "genuine",
        "नाश्त्यासाठी पोहे ठेवले आहेत, गरम करून खा.",
    ),
    (
        "genuine",
        "माझी बस ७.१५ ला आहे, थांब्यावर भेट.",
    ),
    (
        "genuine",
        "कालचा फोटो पाठवलास का? पाहायचा होता.",
    ),
    (
        "suspicious",
        "तुमच्या mobile wallet वर बक्षीस जमा, release करण्यासाठी PIN <OTP> सांगा.",
    ),
    (
        "suspicious",
        "वीज बिल थकले; रात्री connection कट होईल. त्वरित link <URL> वर payment करा.",
    ),
    (
        "suspicious",
        "नोकरी निश्चित, कागदपत्रांसाठी आधी refundable deposit पाठवा.",
    ),
    (
        "suspicious",
        "तुमच्या parcel मधील नियमबाह्य वस्तू सोडवण्यासाठी officer fee भरा <URL>.",
    ),
    (
        "suspicious",
        "तुमचे Aadhaar बंद होणार; verification साठी <URL> वर OTP <OTP> लिहा.",
    ),
]


def _clean_dataset(path: Path) -> pd.DataFrame:
    if not path.is_file():
        raise FileNotFoundError(f"Dataset not found: {path}")
    frame = pd.read_csv(path, encoding="utf-8-sig")
    required = {TEXT_COLUMN, LABEL_COLUMN}
    missing_columns = required.difference(frame.columns)
    if missing_columns:
        raise ValueError(f"CSV is missing required columns: {sorted(missing_columns)}")

    missing_counts = frame.isna().sum().to_dict()
    exact_duplicate_rows = int(
        frame[TEXT_COLUMN]
        .dropna()
        .astype(str)
        .duplicated(keep=False)
        .sum()
    )
    frame = frame.dropna(subset=[TEXT_COLUMN, LABEL_COLUMN]).copy()
    frame[TEXT_COLUMN] = frame[TEXT_COLUMN].astype(str).str.strip()
    frame[LABEL_COLUMN] = frame[LABEL_COLUMN].astype(str).str.strip().str.casefold()
    frame = frame[frame[TEXT_COLUMN] != ""].copy()
    unexpected_labels = sorted(set(frame[LABEL_COLUMN]) - set(LABEL_ORDER))
    if unexpected_labels:
        raise ValueError(f"Unexpected labels: {unexpected_labels}")
    if frame.empty:
        raise ValueError("No non-empty labelled messages remain.")

    normalized_text = (
        frame[TEXT_COLUMN].str.casefold().str.split().str.join(" ")
    )
    duplicate_mask = normalized_text.duplicated(keep=False)
    label_counts = (
        pd.DataFrame(
            {
                "normalized_text": normalized_text,
                "label": frame[LABEL_COLUMN],
            }
        )
        .groupby("normalized_text")["label"]
        .nunique()
    )
    conflicting_texts = set(label_counts[label_counts > 1].index)
    conflicting_mask = normalized_text.isin(conflicting_texts)
    if conflicting_mask.any():
        raise ValueError(
            f"Found {int(conflicting_mask.sum())} rows with conflicting labels "
            "for duplicate normalized message text; review the data before training."
        )

    print("Dataset audit:")
    print(f"  Rows after removing missing/empty text or labels: {len(frame)}")
    print(f"  Columns: {frame.columns.tolist()}")
    print(f"  Missing values before cleaning: {missing_counts}")
    print(
        f"  Exact duplicate message rows: {exact_duplicate_rows}"
    )
    print(
        "  Normalized duplicate message rows: "
        f"{int(duplicate_mask.sum())}"
    )
    print(f"  Conflicting duplicate messages: {len(conflicting_texts)}")
    print(f"  Label distribution: {frame[LABEL_COLUMN].value_counts().to_dict()}")
    return frame.reset_index(drop=True)


def _pipeline(classifier: Any, vectorizer: Any) -> Pipeline:
    return Pipeline([("tfidf", vectorizer), ("classifier", classifier)])


def _candidate_grids() -> list[tuple[str, Pipeline, list[dict[str, list[Any]]]]]:
    char_vectorizer = TfidfVectorizer(
        analyzer="char", min_df=1, sublinear_tf=True
    )
    word_vectorizer = TfidfVectorizer(
        analyzer="word", min_df=1, sublinear_tf=True
    )
    combined_vectorizer = FeatureUnion(
        [
            (
                "word",
                TfidfVectorizer(
                    analyzer="word", min_df=1, sublinear_tf=True
                ),
            ),
            (
                "char",
                TfidfVectorizer(
                    analyzer="char", min_df=1, sublinear_tf=True
                ),
            ),
        ]
    )

    return [
        (
            "Character TF-IDF + MultinomialNB",
            _pipeline(MultinomialNB(), char_vectorizer),
            [
                {
                    "tfidf__ngram_range": [(2, 4), (2, 5)],
                    "classifier__alpha": [0.1, 1.0, 5.0],
                }
            ],
        ),
        (
            "Word TF-IDF + MultinomialNB",
            _pipeline(MultinomialNB(), word_vectorizer),
            [
                {
                    "tfidf__ngram_range": [(1, 1), (1, 2)],
                    "classifier__alpha": [0.1, 1.0, 5.0],
                }
            ],
        ),
        (
            "Character TF-IDF + LogisticRegression",
            _pipeline(
                LogisticRegression(
                    alpha=1.0, max_iter=2000, random_state=RANDOM_STATE
                ),
                char_vectorizer,
            ),
            [
                {
                    "tfidf__ngram_range": [(2, 4), (2, 5)],
                    "classifier__alpha": [10.0, 1.0, 0.1],
                    "classifier__class_weight": [None, "balanced"],
                }
            ],
        ),
        (
            "Word TF-IDF + LogisticRegression",
            _pipeline(
                LogisticRegression(
                    alpha=1.0, max_iter=2000, random_state=RANDOM_STATE
                ),
                word_vectorizer,
            ),
            [
                {
                    "tfidf__ngram_range": [(1, 1), (1, 2)],
                    "classifier__alpha": [10.0, 1.0, 0.1],
                    "classifier__class_weight": [None, "balanced"],
                }
            ],
        ),
        (
            "Character TF-IDF + LinearSVC",
            _pipeline(LinearSVC(random_state=RANDOM_STATE), char_vectorizer),
            [
                {
                    "tfidf__ngram_range": [(2, 4), (2, 5)],
                    "classifier__C": [0.1, 1.0, 10.0],
                    "classifier__class_weight": [None, "balanced"],
                }
            ],
        ),
        (
            "Word + character TF-IDF + LinearSVC",
            _pipeline(LinearSVC(random_state=RANDOM_STATE), combined_vectorizer),
            [
                {
                    "tfidf__word__ngram_range": [(1, 1), (1, 2)],
                    "tfidf__char__ngram_range": [(2, 4), (2, 5)],
                    "classifier__C": [0.1, 1.0, 10.0],
                    "classifier__class_weight": [None, "balanced"],
                }
            ],
        ),
    ]


def _select_cv_candidate(results: dict[str, Any]) -> int:
    recalls = results["mean_test_spam_recall"]
    f1_scores = results["mean_test_f1"]
    precisions = results["mean_test_spam_precision"]
    accuracies = results["mean_test_accuracy"]
    return max(
        range(len(recalls)),
        key=lambda index: (
            recalls[index],
            f1_scores[index],
            precisions[index],
            accuracies[index],
        ),
    )


def _metrics_row(name: str, actual: Any, predicted: Any) -> dict[str, Any]:
    matrix = confusion_matrix(actual, predicted, labels=LABEL_ORDER).tolist()
    return {
        "model": name,
        "accuracy": accuracy_score(actual, predicted),
        "spam_precision": precision_score(
            actual, predicted, pos_label="spam", zero_division=0
        ),
        "spam_recall": recall_score(
            actual, predicted, pos_label="spam", zero_division=0
        ),
        "f1_score": f1_score(
            actual, predicted, pos_label="spam", zero_division=0
        ),
        "confusion_matrix_ham_spam": matrix,
    }


def _readable_parameters(
    parameters: dict[str, Any], model_name: str
) -> dict[str, Any]:
    readable = dict(parameters)
    if "classifier__alpha" in readable and "LogisticRegression" in model_name:
        readable["classifier__C"] = round(
            1.0 / float(readable.pop("classifier__alpha")), 6
        )
    return readable


def _historical_original_metrics() -> list[dict[str, Any]]:
    original = pd.read_csv(DEFAULT_DATASET_PATH, encoding="utf-8-sig")
    original[TEXT_COLUMN] = original[TEXT_COLUMN].astype(str).str.strip()
    original[LABEL_COLUMN] = (
        original[LABEL_COLUMN].astype(str).str.strip().str.casefold()
    )
    x_train, x_test, y_train, y_test = train_test_split(
        original[TEXT_COLUMN],
        original[LABEL_COLUMN],
        test_size=TEST_SIZE,
        random_state=RANDOM_STATE,
        stratify=original[LABEL_COLUMN],
    )
    vectorizer = joblib.load(BASELINE_VECTORIZER_PATH)
    baseline = joblib.load(BASELINE_MODEL_PATH)
    previous_pipeline_path = MODEL_DIR / "improved_sms_pipeline.joblib"
    previous_pipeline = joblib.load(previous_pipeline_path)
    baseline_result = _metrics_row(
        "Original baseline (24-row test)",
        y_test,
        baseline.predict(vectorizer.transform(x_test)),
    )
    previous_result = _metrics_row(
        "Previous improved pipeline (24-row test)",
        y_test,
        previous_pipeline.predict(x_test),
    )
    return [baseline_result, previous_result]


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Compare SMS spam/ham pipelines with training-only cross-validation."
    )
    parser.add_argument(
        "--dataset",
        type=Path,
        default=DEFAULT_DATASET_PATH,
        help=(
            "CSV path (relative paths are resolved from the project root). "
            "Defaults to datasets/raw/marathi_sms_test_small.csv."
        ),
    )
    parser.add_argument(
        "--output-model",
        type=Path,
        default=DEFAULT_MODEL_PATH,
        help=(
            "Path for the selected pipeline. The default preserves the original "
            "script behavior; use a new path to keep earlier models untouched."
        ),
    )
    args = parser.parse_args()
    dataset_path = args.dataset.expanduser()
    if not dataset_path.is_absolute():
        dataset_path = PROJECT_ROOT / dataset_path
    output_model_path = args.output_model.expanduser()
    if not output_model_path.is_absolute():
        output_model_path = PROJECT_ROOT / output_model_path

    frame = _clean_dataset(dataset_path)
    class_counts = frame[LABEL_COLUMN].value_counts()
    test_count = math.ceil(len(frame) * TEST_SIZE)
    train_count = len(frame) - test_count
    if (
        class_counts.min() < N_SPLITS
        or test_count < len(class_counts)
        or train_count < len(class_counts)
    ):
        raise ValueError(
            "Not enough samples in each class for the configured stratified "
            "split and cross-validation."
        )

    x_train, x_test, y_train, y_test = train_test_split(
        frame[TEXT_COLUMN],
        frame[LABEL_COLUMN],
        test_size=TEST_SIZE,
        random_state=RANDOM_STATE,
        stratify=frame[LABEL_COLUMN],
    )
    cv = StratifiedKFold(
        n_splits=N_SPLITS, shuffle=True, random_state=RANDOM_STATE
    )
    scoring = {
        "accuracy": "accuracy",
        "spam_precision": make_scorer(
            precision_score, pos_label="spam", zero_division=0
        ),
        "spam_recall": make_scorer(
            recall_score, pos_label="spam", zero_division=0
        ),
        "f1": make_scorer(f1_score, pos_label="spam", zero_division=0),
    }

    print(
        f"\nFixed stratified split: train={len(x_train)}, test={len(x_test)}, "
        f"random_state={RANDOM_STATE}"
    )
    print(
        f"Using {N_SPLITS}-fold stratified cross-validation on training rows only "
        f"({len(x_train)} rows)."
    )
    print(
        "Each CV fold is tiny; these scores are exploratory and should not be "
        "treated as stable performance estimates."
    )

    cv_results: list[dict[str, Any]] = []
    fitted_searches: list[dict[str, Any]] = []
    for name, pipeline, parameter_grids in _candidate_grids():
        search = GridSearchCV(
            estimator=pipeline,
            param_grid=parameter_grids,
            scoring=scoring,
            refit=_select_cv_candidate,
            cv=cv,
            n_jobs=1,
            error_score="raise",
            return_train_score=False,
        )
        search.fit(x_train, y_train)
        oof_predictions = cross_val_predict(
            search.best_estimator_,
            x_train,
            y_train,
            cv=cv,
            n_jobs=1,
        )
        metrics = _metrics_row(name, y_train, oof_predictions)
        metrics["best_parameters"] = _readable_parameters(
            search.best_params_, name
        )
        cv_results.append(metrics)
        fitted_searches.append(
            {
                "name": name,
                "search": search,
                "oof_metrics": metrics,
            }
        )

    best = max(
        fitted_searches,
        key=lambda item: (
            item["oof_metrics"]["spam_recall"],
            item["oof_metrics"]["f1_score"],
            item["oof_metrics"]["spam_precision"],
            item["oof_metrics"]["accuracy"],
        ),
    )
    best_pipeline = best["search"].best_estimator_
    output_model_path.parent.mkdir(parents=True, exist_ok=True)
    joblib.dump(best_pipeline, output_model_path)

    print("\nCross-validation comparison (out-of-fold predictions, train set only):")
    print(
        f"{'Model':48} {'Accuracy':>9} {'Precision':>10} "
        f"{'Recall':>9} {'F1':>9}  Confusion matrix"
    )
    for result in cv_results:
        print(
            f"{result['model']:48} "
            f"{result['accuracy']:9.2%} "
            f"{result['spam_precision']:10.2%} "
            f"{result['spam_recall']:9.2%} "
            f"{result['f1_score']:9.2%}  "
            f"{result['confusion_matrix_ham_spam']}"
        )
        print(f"  Selected CV parameters: {result['best_parameters']}")

    vectorizer = joblib.load(BASELINE_VECTORIZER_PATH)
    baseline_model = joblib.load(BASELINE_MODEL_PATH)
    baseline_predictions = baseline_model.predict(vectorizer.transform(x_test))
    baseline_metrics = _metrics_row(
        "Original char TF-IDF + MultinomialNB",
        y_test,
        baseline_predictions,
    )

    improved_predictions = best_pipeline.predict(x_test)
    improved_metrics = _metrics_row(
        best["name"] + " (selected by CV)",
        y_test,
        improved_predictions,
    )

    print(
        f"\nSingle held-out test evaluation ({len(x_test)} messages; "
        "not used for tuning):"
    )
    print(
        f"{'Model':48} {'Accuracy':>9} {'Precision':>10} "
        f"{'Recall':>9} {'F1':>9}  Confusion matrix"
    )
    for result in (baseline_metrics, improved_metrics):
        print(
            f"{result['model']:48} "
            f"{result['accuracy']:9.2%} "
            f"{result['spam_precision']:10.2%} "
            f"{result['spam_recall']:9.2%} "
            f"{result['f1_score']:9.2%}  "
            f"{result['confusion_matrix_ham_spam']}"
        )

    if dataset_path.resolve() != DEFAULT_DATASET_PATH.resolve():
        print(
            "\nHistorical results on the original 24-row dataset "
            "(separate test set; not directly equivalent):"
        )
        print(
            f"{'Model':48} {'Accuracy':>9} {'Precision':>10} "
            f"{'Recall':>9} {'F1':>9}  Confusion matrix"
        )
        for result in _historical_original_metrics():
            print(
                f"{result['model']:48} "
                f"{result['accuracy']:9.2%} "
                f"{result['spam_precision']:10.2%} "
                f"{result['spam_recall']:9.2%} "
                f"{result['f1_score']:9.2%}  "
                f"{result['confusion_matrix_ham_spam']}"
            )
        print(
            "The original and 100-row test sets have different messages and "
            "sample counts; compare these results only as separate diagnostics."
        )

    print(f"\nBest CV candidate: {best['name']}")
    print(
        "Best CV parameters: "
        f"{_readable_parameters(best['search'].best_params_, best['name'])}"
    )
    print(f"Saved separate pipeline: {output_model_path}")
    print(
        "\nOriginal baseline accuracy vs improved candidate accuracy "
        f"(same held-out split): {baseline_metrics['accuracy']:.2%} vs "
        f"{improved_metrics['accuracy']:.2%}"
    )

    print("\nManual examples (hand-written; not part of train/CV/test evaluation):")
    for expected_kind, message in MANUAL_MESSAGES:
        predicted = best_pipeline.predict([message])[0]
        print(
            f"  [{expected_kind}; model says {predicted}] {message}"
        )

    metadata_path = dataset_path.with_name(
        f"{dataset_path.stem}_metadata.json"
    )
    if metadata_path.is_file():
        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        print(f"\nDataset provenance: {metadata.get('dataset_type', 'unspecified')}.")
        print(metadata.get("synthetic_notice", ""))
    print(
        f"\nWARNING: only {len(frame)} dataset messages are available. The "
        f"{len(x_test)}-message test set and {N_SPLITS}-fold CV results are too "
        "small to estimate real-world accuracy. Spam/ham labels are not verified "
        "fraud labels."
    )


if __name__ == "__main__":
    main()
