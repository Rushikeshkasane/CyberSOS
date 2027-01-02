"""Train and evaluate the isolated experimental Marathi SMS v3 candidate."""

from __future__ import annotations

import argparse
import csv
import json
import unicodedata
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import joblib
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.metrics import (
    accuracy_score,
    confusion_matrix,
    f1_score,
    make_scorer,
    precision_score,
    recall_score,
)
from sklearn.model_selection import RandomizedSearchCV, StratifiedGroupKFold
from sklearn.pipeline import FeatureUnion, Pipeline
from sklearn.svm import LinearSVC

from ml.marathi_v3_text import NFCNormalizer
from ml_practice.generate_advanced_datasets import NearDuplicateIndex, _norm


ROOT = Path(__file__).resolve().parents[1]
DATA_DIR = Path(__file__).resolve().parent / "data"
DATASET_PATH = DATA_DIR / "marathi_sms_advanced_v3.csv"
REGRESSION_PATH = DATA_DIR / "marathi_sms_advanced_v3_regression.csv"
V2_MODEL_PATH = (
    Path(__file__).resolve().parent
    / "saved_models"
    / "sms_advanced_pipeline_v2.joblib"
)
MODEL_PATH = (
    Path(__file__).resolve().parent
    / "saved_models"
    / "sms_advanced_pipeline_v3.joblib"
)
MANIFEST_PATH = (
    Path(__file__).resolve().parent
    / "saved_models"
    / "sms_advanced_pipeline_v3_manifest.json"
)
REPORT_DIR = ROOT / "reports" / "marathi_sms_advanced_v3"
LABELS = ["ham", "spam"]
RANDOM_STATE = 20261230
CV_FOLDS = 5
SEARCH_ITERATIONS = 32
NEAR_DUPLICATE_SIMILARITY = 0.86

REPORT_PATHS = {
    "training_report": REPORT_DIR / "training_report.json",
    "comparison": REPORT_DIR / "model_comparison.csv",
    "regression": REPORT_DIR / "regression_results.csv",
    "errors": REPORT_DIR / "error_analysis.csv",
    "validation_search": REPORT_DIR / "validation_metrics.json",
}


def _read_csv(path: Path, required: set[str]) -> list[dict[str, str]]:
    if not path.is_file():
        raise FileNotFoundError(f"Required dataset not found: {path}")
    with path.open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream)
        columns = set(reader.fieldnames or [])
        missing = required - columns
        if missing:
            raise ValueError(f"{path.name} is missing columns: {sorted(missing)}")
        rows = [
            {key: (value or "").strip() for key, value in row.items() if key}
            for row in reader
        ]
    return rows


def _metrics(actual: list[str], predicted: list[str]) -> dict[str, Any]:
    matrix = confusion_matrix(actual, predicted, labels=LABELS)
    tn, fp, fn, tp = (int(value) for value in matrix.ravel())
    return {
        "sample_count": len(actual),
        "accuracy": float(accuracy_score(actual, predicted)),
        "spam_precision": float(
            precision_score(actual, predicted, pos_label="spam", zero_division=0)
        ),
        "spam_recall": float(
            recall_score(actual, predicted, pos_label="spam", zero_division=0)
        ),
        "spam_f1": float(
            f1_score(actual, predicted, pos_label="spam", zero_division=0)
        ),
        "false_positives": fp,
        "false_negatives": fn,
        "confusion_matrix_ham_spam": matrix.tolist(),
    }


def _validate_data(
    dataset_rows: list[dict[str, str]],
    regression_rows: list[dict[str, str]],
) -> dict[str, Any]:
    splits = ("train", "validation", "test")
    groups_by_split: dict[str, set[str]] = {}
    templates_by_split: dict[str, set[str]] = {}
    for row in dataset_rows:
        if not row["text"]:
            raise ValueError("Dataset contains an empty message.")
        if row["label"] not in LABELS:
            raise ValueError(f"Unexpected label: {row['label']!r}")
        if row["split"] not in splits:
            raise ValueError(f"Unexpected split: {row['split']!r}")
        if not row["group_id"] or not row["template_id"]:
            raise ValueError("Every row must have a template group and template ID.")
        normalized = unicodedata.normalize("NFC", row["text"])
        row["text"] = normalized
        groups_by_split.setdefault(row["split"], set()).add(row["group_id"])
        templates_by_split.setdefault(row["split"], set()).add(row["template_id"])

    group_labels: dict[str, set[str]] = {}
    for row in dataset_rows:
        group_labels.setdefault(row["group_id"], set()).add(row["label"])
    if any(len(labels) != 1 for labels in group_labels.values()):
        raise ValueError("At least one template group contains conflicting labels.")

    for left, right in (
        ("train", "validation"),
        ("train", "test"),
        ("validation", "test"),
    ):
        if groups_by_split[left] & groups_by_split[right]:
            raise ValueError(f"Template group leakage between {left} and {right}.")
        if templates_by_split[left] & templates_by_split[right]:
            raise ValueError(f"Template ID leakage between {left} and {right}.")

    all_normalized = [_norm(row["text"]) for row in dataset_rows]
    if len(set(all_normalized)) != len(all_normalized):
        raise ValueError("Exact normalized duplicates exist in the v3 dataset.")
    regression_texts = [_norm(row["text"]) for row in regression_rows]
    if len(set(regression_texts)) != len(regression_texts):
        raise ValueError("Regression set contains exact duplicate messages.")
    if set(all_normalized) & set(regression_texts):
        raise ValueError("Regression messages overlap the training dataset exactly.")
    for row in regression_rows:
        if row["label"] not in LABELS or not row["text"]:
            raise ValueError("Regression rows need non-empty text and ham/spam labels.")

    duplicate_index = NearDuplicateIndex([])
    near_duplicate_rows = 0
    for text in all_normalized:
        if duplicate_index.contains(text):
            near_duplicate_rows += 1
        duplicate_index.add(text)
    if near_duplicate_rows:
        raise ValueError(
            f"Detected {near_duplicate_rows} near-duplicate rows in v3 data."
        )
    regression_near_duplicates = sum(
        duplicate_index.contains(text) for text in regression_texts
    )
    if regression_near_duplicates:
        raise ValueError(
            "Regression set overlaps generated data by near-duplicate text "
            f"({regression_near_duplicates} messages)."
        )

    v2_train_path = ROOT / "datasets" / "raw" / "marathi_sms_1000.csv"
    v2_holdout_path = ROOT / "datasets" / "evaluation" / "marathi_sms_holdout.csv"
    v2_leakage: dict[str, int] = {}
    if v2_train_path.is_file():
        v2_train = _read_csv(v2_train_path, {"text", "label"})
        v2_index = NearDuplicateIndex([row["text"] for row in v2_train])
        v3_test = [row for row in dataset_rows if row["split"] == "test"]
        v2_leakage["v3_test_near_v2_training"] = sum(
            v2_index.contains(row["text"]) for row in v3_test
        )
    if v2_holdout_path.is_file():
        v2_holdout = _read_csv(v2_holdout_path, {"text", "label"})
        v2_index = NearDuplicateIndex([row["text"] for row in v2_holdout])
        v3_test = [row for row in dataset_rows if row["split"] == "test"]
        v2_leakage["v3_test_near_v2_holdout"] = sum(
            v2_index.contains(row["text"]) for row in v3_test
        )

    return {
        "row_count": len(dataset_rows),
        "class_counts": dict(Counter(row["label"] for row in dataset_rows)),
        "split_counts": {
            split: {
                "rows": sum(row["split"] == split for row in dataset_rows),
                "labels": dict(
                    Counter(
                        row["label"]
                        for row in dataset_rows
                        if row["split"] == split
                    )
                ),
                "groups": len(groups_by_split[split]),
            }
            for split in splits
        },
        "script_counts_by_split": {
            split: dict(
                Counter(
                    row["script"]
                    for row in dataset_rows
                    if row["split"] == split
                )
            )
            for split in splits
        },
        "exact_duplicate_rows": 0,
        "near_duplicate_rows_at_similarity_0_86": near_duplicate_rows,
        "regression_exact_overlap": 0,
        "regression_near_duplicate_overlap": regression_near_duplicates,
        "near_overlap_with_v2_data": v2_leakage,
        "group_overlap_across_splits": False,
    }


def _build_pipeline() -> Pipeline:
    features = FeatureUnion(
        [
            (
                "word",
                TfidfVectorizer(
                    analyzer="word",
                    ngram_range=(1, 2),
                    min_df=1,
                    sublinear_tf=True,
                ),
            ),
            (
                "char",
                TfidfVectorizer(
                    analyzer="char",
                    ngram_range=(2, 5),
                    min_df=1,
                    sublinear_tf=True,
                ),
            ),
        ]
    )
    return Pipeline(
        [
            ("unicode_nfc", NFCNormalizer()),
            ("features", features),
            ("classifier", LinearSVC(random_state=RANDOM_STATE)),
        ]
    )


def _search_parameters() -> dict[str, list[Any]]:
    return {
        "features__word__ngram_range": [(1, 1), (1, 2)],
        "features__word__min_df": [1, 2, 3],
        "features__word__sublinear_tf": [True, False],
        "features__char__ngram_range": [(2, 5), (3, 6)],
        "features__char__min_df": [1, 2, 3],
        "features__char__sublinear_tf": [True, False],
        "classifier__C": [0.1, 0.5, 1.0, 2.0, 5.0, 10.0],
        "classifier__class_weight": [None, "balanced"],
    }


def _script_metrics(
    rows: list[dict[str, str]], predictions: list[str]
) -> dict[str, dict[str, Any]]:
    output: dict[str, dict[str, Any]] = {}
    for script in ("devanagari", "mixed", "roman"):
        indexes = [
            index for index, row in enumerate(rows) if row["script"] == script
        ]
        output[script] = _metrics(
            [rows[index]["label"] for index in indexes],
            [predictions[index] for index in indexes],
        )
    return output


def _category_metrics(
    rows: list[dict[str, str]], predictions: list[str]
) -> dict[str, dict[str, Any]]:
    output: dict[str, dict[str, Any]] = {}
    for category in sorted({row["category"] for row in rows}):
        indexes = [
            index
            for index, row in enumerate(rows)
            if row["category"] == category
        ]
        output[category] = _metrics(
            [rows[index]["label"] for index in indexes],
            [predictions[index] for index in indexes],
        )
    return output


def _write_csv(
    path: Path, rows: list[dict[str, Any]], fieldnames: list[str]
) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=fieldnames, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)


def _dump_json(path: Path, result: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        json.dumps(result, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )


def _assert_outputs_are_new(overwrite: bool) -> None:
    targets = [MODEL_PATH, MANIFEST_PATH, *REPORT_PATHS.values()]
    existing = [str(path) for path in targets if path.exists()]
    if existing and not overwrite:
        raise FileExistsError(
            "Refusing to overwrite existing v3 model/report files: "
            + ", ".join(existing)
            + ". Use --overwrite only if you intentionally want to retrain v3."
        )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--overwrite",
        action="store_true",
        help="Replace only advanced_v3 model and report outputs.",
    )
    args = parser.parse_args()
    _assert_outputs_are_new(args.overwrite)
    required_columns = {
        "text",
        "label",
        "category",
        "script",
        "group_id",
        "template_id",
        "split",
        "source",
    }
    rows = _read_csv(DATASET_PATH, required_columns)
    regression_rows = _read_csv(
        REGRESSION_PATH,
        {"case_id", "text", "label", "script", "category", "source"},
    )
    audit = _validate_data(rows, regression_rows)
    if audit["row_count"] < 1800:
        raise ValueError(
            f"Expected approximately 2,000 messages; found {audit['row_count']}."
        )
    print("Dataset audit:")
    print(
        f"  rows={audit['row_count']}; classes={audit['class_counts']}; "
        f"split counts={audit['split_counts']}"
    )
    print(
        "  exact duplicates=0; near duplicates at >=0.86="
        f"{audit['near_duplicate_rows_at_similarity_0_86']}; "
        "regression overlaps=0"
    )
    print(f"  near overlap with v2 datasets: {audit['near_overlap_with_v2_data']}")

    train_rows = [row for row in rows if row["split"] == "train"]
    validation_rows = [row for row in rows if row["split"] == "validation"]
    test_rows = [row for row in rows if row["split"] == "test"]
    x_train = [row["text"] for row in train_rows]
    y_train = [row["label"] for row in train_rows]
    train_groups = [row["group_id"] for row in train_rows]
    cv = StratifiedGroupKFold(
        n_splits=CV_FOLDS,
        shuffle=True,
        random_state=RANDOM_STATE,
    )
    scoring = {
        "spam_f1": make_scorer(
            f1_score, pos_label="spam", zero_division=0
        ),
        "spam_recall": make_scorer(
            recall_score, pos_label="spam", zero_division=0
        ),
        "spam_precision": make_scorer(
            precision_score, pos_label="spam", zero_division=0
        ),
        "accuracy": "accuracy",
    }
    search = RandomizedSearchCV(
        estimator=_build_pipeline(),
        param_distributions=_search_parameters(),
        n_iter=SEARCH_ITERATIONS,
        scoring=scoring,
        refit="spam_f1",
        cv=cv,
        random_state=RANDOM_STATE,
        n_jobs=1,
        error_score="raise",
        return_train_score=False,
    )
    print(
        f"Training: {CV_FOLDS}-fold StratifiedGroupKFold; "
        f"{SEARCH_ITERATIONS} hyperparameter samples; spam F1 selection."
    )
    search.fit(x_train, y_train, groups=train_groups)
    best_index = int(search.best_index_)
    cv_metrics = {
        "accuracy": float(search.cv_results_["mean_test_accuracy"][best_index]),
        "spam_precision": float(
            search.cv_results_["mean_test_spam_precision"][best_index]
        ),
        "spam_recall": float(
            search.cv_results_["mean_test_spam_recall"][best_index]
        ),
        "spam_f1": float(search.cv_results_["mean_test_spam_f1"][best_index]),
    }
    candidate = search.best_estimator_

    validation_predictions = candidate.predict(
        [row["text"] for row in validation_rows]
    ).tolist()
    validation_metrics = _metrics(
        [row["label"] for row in validation_rows],
        validation_predictions,
    )
    test_predictions = candidate.predict(
        [row["text"] for row in test_rows]
    ).tolist()
    test_metrics = _metrics(
        [row["label"] for row in test_rows],
        test_predictions,
    )
    test_metrics["by_script"] = _script_metrics(test_rows, test_predictions)
    test_metrics["by_category"] = _category_metrics(test_rows, test_predictions)

    regression_messages = [row["text"] for row in regression_rows]
    regression_predictions = candidate.predict(regression_messages).tolist()
    regression_metrics = _metrics(
        [row["label"] for row in regression_rows],
        regression_predictions,
    )
    regression_metrics["by_script"] = _script_metrics(
        regression_rows, regression_predictions
    )

    v2_model = joblib.load(V2_MODEL_PATH)
    v2_test_predictions = v2_model.predict(
        [row["text"] for row in test_rows]
    ).tolist()
    v2_test_metrics = _metrics(
        [row["label"] for row in test_rows],
        v2_test_predictions,
    )
    v2_test_metrics["by_script"] = _script_metrics(
        test_rows, v2_test_predictions
    )
    v2_regression_predictions = v2_model.predict(regression_messages).tolist()
    v2_regression_metrics = _metrics(
        [row["label"] for row in regression_rows],
        v2_regression_predictions,
    )
    v2_regression_metrics["by_script"] = _script_metrics(
        regression_rows, v2_regression_predictions
    )

    if audit["near_overlap_with_v2_data"].get("v3_test_near_v2_training", 0):
        v2_test_comparable = False
    else:
        v2_test_comparable = True

    error_rows: list[dict[str, Any]] = []
    for model_name, predictions, source_rows in (
        ("advanced_v2", v2_test_predictions, test_rows),
        ("advanced_v3", test_predictions, test_rows),
    ):
        for row, prediction in zip(source_rows, predictions):
            if prediction != row["label"]:
                error_rows.append(
                    {
                        "model": model_name,
                        "split": "test",
                        "text": row["text"],
                        "actual": row["label"],
                        "predicted": prediction,
                        "script": row["script"],
                        "category": row["category"],
                        "group_id": row["group_id"],
                    }
                )
    for model_name, predictions in (
        ("advanced_v2", v2_regression_predictions),
        ("advanced_v3", regression_predictions),
    ):
        for row, prediction in zip(regression_rows, predictions):
            if prediction == row["label"]:
                continue
            error_rows.append(
                {
                    "model": model_name,
                    "split": "manual_regression",
                    "text": row["text"],
                    "actual": row["label"],
                    "predicted": prediction,
                    "script": row["script"],
                    "category": row["category"],
                    "group_id": row["case_id"],
                }
            )

    comparison_rows = []
    for model_name, data_name, metrics, comparable in (
        ("advanced_v2", "v3_synthetic_test", v2_test_metrics, v2_test_comparable),
        ("advanced_v3", "v3_synthetic_test", test_metrics, True),
        ("advanced_v2", "manual_regression", v2_regression_metrics, True),
        ("advanced_v3", "manual_regression", regression_metrics, True),
    ):
        comparison_rows.append(
            {
                "model": model_name,
                "dataset": data_name,
                "sample_count": metrics["sample_count"],
                "accuracy": metrics["accuracy"],
                "spam_precision": metrics["spam_precision"],
                "spam_recall": metrics["spam_recall"],
                "spam_f1": metrics["spam_f1"],
                "false_positives": metrics["false_positives"],
                "false_negatives": metrics["false_negatives"],
                "devanagari_accuracy": metrics["by_script"]["devanagari"][
                    "accuracy"
                ],
                "devanagari_spam_recall": metrics["by_script"]["devanagari"][
                    "spam_recall"
                ],
                "mixed_accuracy": metrics["by_script"]["mixed"]["accuracy"],
                "roman_accuracy": metrics["by_script"]["roman"]["accuracy"],
                "roman_spam_recall": metrics["by_script"]["roman"]["spam_recall"],
                "directly_comparable_on_same_dataset": comparable,
            }
        )

    MODEL_PATH.parent.mkdir(parents=True, exist_ok=True)
    joblib.dump(candidate, MODEL_PATH)
    manifest = {
        "model_version": "advanced_v3",
        "model_name": "CyberSOS Marathi experimental spam/ham LinearSVC",
        "training_date_utc": datetime.now(timezone.utc).isoformat(),
        "algorithm": "LinearSVC",
        "label_meanings": {
            "spam": "dataset-labeled spam; not confirmed fraud",
            "ham": "dataset-labeled ham; not guaranteed safe",
        },
        "dataset_path": str(DATASET_PATH.relative_to(ROOT)),
        "dataset_rows": len(rows),
        "training_rows": len(train_rows),
        "validation_rows": len(validation_rows),
        "synthetic_test_rows": len(test_rows),
        "regression_rows": len(regression_rows),
        "class_counts": audit["class_counts"],
        "random_seed": RANDOM_STATE,
        "group_split": (
            "Category families split before message variants were generated; "
            "all script variants of a category remain in one partition."
        ),
        "cross_validation": {
            "method": "StratifiedGroupKFold",
            "folds": CV_FOLDS,
            "random_search_iterations": SEARCH_ITERATIONS,
            "selection_metric": "spam F1",
            "metrics": cv_metrics,
        },
        "best_parameters": search.best_params_,
        "features": {
            "unicode_normalization": "NFC",
            "model_input": "SMS text only",
            "word_tfidf": {
                "analyzer": "word",
                "ngram_range": list(
                    candidate.named_steps["features"]
                    .transformer_list[0][1]
                    .ngram_range
                ),
                "min_df": candidate.named_steps["features"]
                .transformer_list[0][1]
                .min_df,
                "sublinear_tf": candidate.named_steps["features"]
                .transformer_list[0][1]
                .sublinear_tf,
            },
            "character_tfidf": {
                "analyzer": "char",
                "ngram_range": list(
                    candidate.named_steps["features"]
                    .transformer_list[1][1]
                    .ngram_range
                ),
                "min_df": candidate.named_steps["features"]
                .transformer_list[1][1]
                .min_df,
                "sublinear_tf": candidate.named_steps["features"]
                .transformer_list[1][1]
                .sublinear_tf,
            },
            "linear_svc_threshold": 0.0,
            "threshold_note": (
                "The default LinearSVC decision boundary is retained so "
                "pipeline.predict() matches evaluation predictions."
            ),
        },
        "validation_metrics": validation_metrics,
        "synthetic_test_metrics": test_metrics,
        "manual_regression_metrics": regression_metrics,
        "advanced_v2_same_test_metrics": v2_test_metrics,
        "advanced_v2_manual_regression_metrics": v2_regression_metrics,
        "advanced_v2_test_comparable": v2_test_comparable,
        "historical_advanced_v2_holdout_accuracy": 0.97,
        "historical_v2_holdout_comparability": (
            "Not directly comparable: the earlier 97% result used a different "
            "synthetic holdout, which had already been inspected."
        ),
        "data_quality_audit": audit,
        "synthetic_data_disclosure": (
            "The entire v3 dataset and the final synthetic test are generated "
            "from hand-authored category/script phrase families. This does not "
            "measure real-world performance."
        ),
        "synthetic_test_blindness": (
            "This category-level test partition was previously evaluated for an "
            "earlier v3 candidate. Current metrics are diagnostic, not a fully "
            "untouched final estimate."
        ),
        "regression_set_used_for_training_or_selection": False,
        "active_flask_model_configuration_changed": False,
        "limitations": [
            "All v3 rows are synthetic; labels are spam/ham, not verified fraud.",
            "The synthetic test shares the synthetic-data design process and cannot "
            "establish real-world accuracy.",
            "The category-level synthetic test partition was previously viewed for "
            "an earlier v3 candidate, so it is not a fully blind final test.",
            "The 30-message regression file is a small manually authored diagnostic set.",
            "The classifier is sensitive to script, spelling, and distribution shifts.",
            "A 97% historical v2 score on a different synthetic holdout is not "
            "directly comparable to v3 test metrics.",
        ],
        "model_artifact": str(MODEL_PATH.relative_to(ROOT)),
    }
    _dump_json(MANIFEST_PATH, manifest)
    _dump_json(
        REPORT_PATHS["training_report"],
        {
            "model_version": "advanced_v3",
            "dataset_audit": audit,
            "best_algorithm": "LinearSVC",
            "best_parameters": search.best_params_,
            "cv_metrics": cv_metrics,
            "validation_metrics": validation_metrics,
            "synthetic_test_metrics": test_metrics,
            "manual_regression_metrics": regression_metrics,
            "advanced_v2_same_test_metrics": v2_test_metrics,
            "advanced_v2_manual_regression_metrics": v2_regression_metrics,
            "advanced_v2_test_comparable": v2_test_comparable,
            "historical_v2_holdout_accuracy": 0.97,
            "synthetic_data_disclosure": manifest["synthetic_data_disclosure"],
            "synthetic_test_blindness": manifest["synthetic_test_blindness"],
            "known_limitations": manifest["limitations"],
        },
    )
    _dump_json(
        REPORT_PATHS["validation_search"],
        {
            "best_cv_metrics": cv_metrics,
            "validation_metrics": validation_metrics,
            "best_parameters": search.best_params_,
            "final_test_used_for_selection": False,
            "final_test_is_fully_blind": False,
        },
    )
    _write_csv(
        REPORT_PATHS["comparison"],
        comparison_rows,
        list(comparison_rows[0]),
    )
    regression_report_rows = []
    for row, old_prediction, new_prediction in zip(
        regression_rows,
        v2_regression_predictions,
        regression_predictions,
    ):
        regression_report_rows.append(
            {
                **row,
                "advanced_v2_prediction": old_prediction,
                "advanced_v2_correct": old_prediction == row["label"],
                "advanced_v3_prediction": new_prediction,
                "advanced_v3_correct": new_prediction == row["label"],
            }
        )
    _write_csv(
        REPORT_PATHS["regression"],
        regression_report_rows,
        list(regression_report_rows[0]),
    )
    _write_csv(
        REPORT_PATHS["errors"],
        error_rows,
        [
            "model",
            "split",
            "text",
            "actual",
            "predicted",
            "script",
            "category",
            "group_id",
        ],
    )

    print("\nSelected parameters:")
    print(json.dumps(search.best_params_, ensure_ascii=False, sort_keys=True))
    print(f"  training CV accuracy={cv_metrics['accuracy']:.2%}")
    print(
        f"  validation accuracy={validation_metrics['accuracy']:.2%}; "
        f"spam precision={validation_metrics['spam_precision']:.2%}; "
        f"recall={validation_metrics['spam_recall']:.2%}; "
        f"F1={validation_metrics['spam_f1']:.2%}; "
        f"FN={validation_metrics['false_negatives']}"
    )
    print(
        f"  synthetic test accuracy={test_metrics['accuracy']:.2%}; "
        f"spam precision={test_metrics['spam_precision']:.2%}; "
        f"recall={test_metrics['spam_recall']:.2%}; "
        f"F1={test_metrics['spam_f1']:.2%}; "
        f"FP={test_metrics['false_positives']}; "
        f"FN={test_metrics['false_negatives']}; "
        f"confusion={test_metrics['confusion_matrix_ham_spam']}"
    )
    print("  Test metrics by script:")
    for script, metrics in test_metrics["by_script"].items():
        print(
            f"    {script} n={metrics['sample_count']}: "
            f"accuracy={metrics['accuracy']:.2%}, "
            f"spam recall={metrics['spam_recall']:.2%}, "
            f"spam F1={metrics['spam_f1']:.2%}"
        )
    print(
        f"  v2 same-test accuracy={v2_test_metrics['accuracy']:.2%}; "
        f"spam recall={v2_test_metrics['spam_recall']:.2%}; "
        f"F1={v2_test_metrics['spam_f1']:.2%}"
    )
    print(
        f"  Regression: v2={sum(a == b for a, b in zip([r['label'] for r in regression_rows], v2_regression_predictions))}/{len(regression_rows)}; "
        f"v3={sum(a == b for a, b in zip([r['label'] for r in regression_rows], regression_predictions))}/{len(regression_rows)}"
    )
    for row, prediction in zip(regression_rows, regression_predictions):
        print(
            f"  {row['case_id']}: expected={row['label']}, "
            f"predicted={prediction}, correct={prediction == row['label']}"
        )
    print(f"Saved new model: {MODEL_PATH}")
    print(f"Saved manifest: {MANIFEST_PATH}")
    print(f"Saved evaluation reports: {REPORT_DIR}")
    print("No Flask configuration or advanced_v2 artifact was modified.")


if __name__ == "__main__":
    main()
