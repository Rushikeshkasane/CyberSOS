"""Train, compare, and evaluate experimental Marathi spam classifiers."""

from __future__ import annotations

import csv
import json
from collections import Counter
from datetime import date
from pathlib import Path
from typing import Any

import joblib
import numpy as np
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (
    accuracy_score,
    confusion_matrix,
    f1_score,
    precision_score,
    recall_score,
)
from sklearn.pipeline import FeatureUnion, Pipeline
from sklearn.svm import LinearSVC

from ml.marathi_v3_text import NFCNormalizer, predict_with_threshold


ROOT = Path(__file__).resolve().parents[1]
DATA_DIR = ROOT / "datasets" / "processed" / "marathi_v3"
REPORT_DIR = ROOT / "reports" / "marathi_v3"
MODEL_DIR = ROOT / "ml" / "models" / "marathi_v3"
LABELS = {"ham": 0, "spam": 1}
VARIANTS = {
    "word_logistic_regression": {
        "title": "Word TF-IDF + Logistic Regression",
        "features": "word",
        "classifier": "logistic_regression",
    },
    "char_logistic_regression": {
        "title": "Character TF-IDF + Logistic Regression",
        "features": "char",
        "classifier": "logistic_regression",
    },
    "word_char_logistic_regression": {
        "title": "Word + Character TF-IDF + Logistic Regression",
        "features": "word_char",
        "classifier": "logistic_regression",
    },
    "word_char_linear_svm": {
        "title": "Word + Character TF-IDF + Linear SVM",
        "features": "word_char",
        "classifier": "linear_svm",
    },
}
REGULARIZATION_VALUES = (0.5, 1.0, 2.0)


def _read_rows(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8-sig", newline="") as stream:
        return [
            {key: value or "" for key, value in row.items() if key is not None}
            for row in csv.DictReader(stream)
        ]


def _write_csv(path: Path, rows: list[dict[str, Any]], columns: list[str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=columns, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)


def _json_write(path: Path, payload: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )


def _make_vectorizer(feature_kind: str) -> Any:
    word = TfidfVectorizer(
        analyzer="word",
        ngram_range=(1, 2),
        min_df=2,
        sublinear_tf=True,
    )
    char = TfidfVectorizer(
        analyzer="char",
        ngram_range=(2, 5),
        min_df=2,
        sublinear_tf=True,
    )
    if feature_kind == "word":
        return word
    if feature_kind == "char":
        return char
    if feature_kind == "word_char":
        return FeatureUnion([("word", word), ("char", char)])
    raise ValueError(f"Unknown feature kind: {feature_kind}")


def _make_pipeline(variant: str, regularization: float) -> Pipeline:
    config = VARIANTS[variant]
    classifier = (
        LogisticRegression(
            alpha=1.0 / regularization,
            max_iter=2000,
            class_weight="balanced",
            random_state=42,
        )
        if config["classifier"] == "logistic_regression"
        else LinearSVC(C=regularization, class_weight="balanced", random_state=42)
    )
    return Pipeline(
        [
            ("unicode_nfc", NFCNormalizer()),
            ("tfidf", _make_vectorizer(config["features"])),
            ("classifier", classifier),
        ]
    )


def _score_predictions(
    actual: list[int], predicted: list[int], sample_count: int
) -> dict[str, Any]:
    matrix = confusion_matrix(actual, predicted, labels=[0, 1])
    tn, fp, fn, tp = (int(value) for value in matrix.ravel())
    return {
        "sample_count": sample_count,
        "accuracy": float(accuracy_score(actual, predicted)),
        "precision": float(precision_score(actual, predicted, zero_division=0)),
        "recall": float(recall_score(actual, predicted, zero_division=0)),
        "f1": float(f1_score(actual, predicted, zero_division=0)),
        "false_positive_rate": float(fp / max(tn + fp, 1)),
        "false_positives": fp,
        "false_negatives": fn,
        "confusion_matrix": {
            "labels": ["ham", "spam"],
            "matrix": matrix.tolist(),
            "true_negative": tn,
            "false_positive": fp,
            "false_negative": fn,
            "true_positive": tp,
        },
    }


def _threshold_values(scores: np.ndarray, probability_scores: bool) -> list[float]:
    if probability_scores:
        return [round(float(value), 4) for value in np.arange(0.20, 0.801, 0.05)]
    quantiles = np.quantile(scores, np.arange(0.10, 0.91, 0.10))
    return sorted({0.0, *(round(float(value), 6) for value in quantiles)})


def _select_validation_configuration(
    actual: list[int], scores: np.ndarray, probability_scores: bool
) -> tuple[dict[str, Any], np.ndarray]:
    best: tuple[tuple[float, float, float, float], dict[str, Any], np.ndarray] | None = None
    for threshold in _threshold_values(scores, probability_scores):
        predictions = (scores >= threshold).astype(int).tolist()
        metrics = _score_predictions(actual, predictions, len(actual))
        sort_key = (
            metrics["recall"],
            metrics["precision"],
            metrics["f1"],
            -metrics["false_positive_rate"],
        )
        result = {**metrics, "threshold": float(threshold)}
        if best is None or sort_key > best[0]:
            best = (sort_key, result, np.asarray(predictions, dtype=int))
    if best is None:
        raise ValueError("No validation threshold candidates were produced.")
    return best[1], best[2]


def _evaluate_groups(
    rows: list[dict[str, str]], actual: list[int], predicted: list[int]
) -> dict[str, Any]:
    results: dict[str, Any] = {}
    for field in ("category", "script"):
        grouped_indices: dict[str, list[int]] = {}
        for index, row in enumerate(rows):
            key = row.get(field, "").strip() or "(missing)"
            grouped_indices.setdefault(key, []).append(index)
        if field == "script":
            grouped_indices.setdefault("devanagari", [])
            grouped_indices.setdefault("roman", [])
        results[field] = {}
        for group, indices in sorted(grouped_indices.items()):
            if not indices:
                results[field][group] = {
                    "sample_count": 0,
                    "accuracy": None,
                    "precision": None,
                    "recall": None,
                    "f1": None,
                    "false_positive_rate": None,
                    "false_positives": 0,
                    "false_negatives": 0,
                    "status": "not_evaluated_no_test_samples",
                }
                continue
            results[field][group] = _score_predictions(
                [actual[index] for index in indices],
                [predicted[index] for index in indices],
                len(indices),
            )
    return results


def _prediction_scores(pipeline: Pipeline, messages: list[str]) -> tuple[np.ndarray, bool]:
    classifier = pipeline.named_steps["classifier"]
    if callable(getattr(classifier, "predict_proba", None)):
        return pipeline.predict_proba(messages)[:, 1], True
    return pipeline.decision_function(messages), False


def _load_compatible_baseline() -> tuple[Any | None, dict[str, Any]]:
    path = ROOT / "ml" / "models" / "sms_spam_model.joblib"
    if not path.is_file():
        return None, {"status": "not_available", "path": str(path.relative_to(ROOT))}
    model = joblib.load(path)
    classes = [str(value).casefold() for value in getattr(model, "classes_", [])]
    if classes == ["ham", "spam"] or classes == ["0", "1"]:
        return model, {
            "status": "compatible",
            "path": str(path.relative_to(ROOT)),
            "classes": classes,
            "class_mapping": {"0": "ham", "1": "spam"},
            "prediction_input": "raw message text, confirmed by ml/test_model.py",
        }
    return None, {
        "status": "incompatible_label_meaning_or_classes",
        "path": str(path.relative_to(ROOT)),
        "classes": classes,
        "expected": ["0", "1"] ,
    }


def _evaluate_baseline(
    model: Any,
    rows: list[dict[str, str]],
    actual: list[int],
) -> tuple[dict[str, Any], list[int]]:
    messages = [row["text"] for row in rows]
    raw_predictions = model.predict(messages)
    predicted: list[int] = []
    for value in raw_predictions:
        label = str(value).casefold()
        if label in {"spam", "1"}:
            predicted.append(1)
        elif label in {"ham", "0"}:
            predicted.append(0)
        else:
            raise ValueError(f"Existing spam baseline returned an unknown class: {value!r}")
    result = _score_predictions(actual, predicted, len(actual))
    result["by_category_and_script"] = _evaluate_groups(rows, actual, predicted)
    return result, predicted


def train_and_evaluate() -> dict[str, Any]:
    split_rows = {
        name: _read_rows(DATA_DIR / f"{name}.csv")
        for name in ("train", "validation", "test")
    }
    if any(not values for values in split_rows.values()):
        raise ValueError(
            "Prepared train, validation, and test CSVs must each contain rows; "
            "run ml/prepare_marathi_v3.py and review its grouped split."
        )
    train_rows = split_rows["train"]
    validation_rows = split_rows["validation"]
    test_rows = split_rows["test"]
    summary_path = DATA_DIR / "data_summary.json"
    preparation = (
        json.loads(summary_path.read_text(encoding="utf-8"))
        if summary_path.is_file()
        else {}
    )
    for row in train_rows + validation_rows + test_rows:
        if row.get("label", "").casefold() not in LABELS:
            raise ValueError("Prepared data contains labels outside ham/spam.")

    group_sets = {
        name: {row.get("split_group", "") for row in values}
        for name, values in split_rows.items()
    }
    if (
        group_sets["train"] & group_sets["validation"]
        or group_sets["train"] & group_sets["test"]
        or group_sets["validation"] & group_sets["test"]
    ):
        raise ValueError("Template/near-duplicate groups leak across data partitions.")

    train_messages = [row["text"] for row in train_rows]
    y_train = [LABELS[row["label"].casefold()] for row in train_rows]
    validation_messages = [row["text"] for row in validation_rows]
    y_validation = [LABELS[row["label"].casefold()] for row in validation_rows]
    test_messages = [row["text"] for row in test_rows]
    y_test = [LABELS[row["label"].casefold()] for row in test_rows]
    if set(y_train) != {0, 1} or set(y_validation) != {0, 1} or set(y_test) != {0, 1}:
        raise ValueError(
            "Train, validation, and test partitions each need both ham and spam "
            "labels for the requested selection/evaluation."
        )

    fitted: dict[str, dict[str, Any]] = {}
    for variant, config in VARIANTS.items():
        variant_results: list[dict[str, Any]] = []
        for regularization in REGULARIZATION_VALUES:
            pipeline = _make_pipeline(variant, regularization)
            pipeline.fit(train_messages, y_train)
            scores, probabilities = _prediction_scores(pipeline, validation_messages)
            validation_metrics, _ = _select_validation_configuration(
                y_validation, scores, probabilities
            )
            variant_results.append(
                {
                    "pipeline": pipeline,
                    "regularization": regularization,
                    "validation_metrics": validation_metrics,
                    "scores_are_probabilities": probabilities,
                }
            )
        best_configuration = max(
            variant_results,
            key=lambda result: (
                result["validation_metrics"]["recall"],
                result["validation_metrics"]["precision"],
                result["validation_metrics"]["f1"],
                -result["validation_metrics"]["false_positive_rate"],
            ),
        )
        fitted[variant] = {
            "title": config["title"],
            "pipeline": best_configuration["pipeline"],
            "regularization": best_configuration["regularization"],
            "validation_metrics": best_configuration["validation_metrics"],
            "scores_are_probabilities": best_configuration["scores_are_probabilities"],
            "classifier": config["classifier"],
            "features": config["features"],
        }

    selected_variant = max(
        fitted,
        key=lambda name: (
            fitted[name]["validation_metrics"]["recall"],
            fitted[name]["validation_metrics"]["precision"],
            fitted[name]["validation_metrics"]["f1"],
            -fitted[name]["validation_metrics"]["false_positive_rate"],
        ),
    )
    selected = fitted[selected_variant]
    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    candidate_path = MODEL_DIR / "candidate.joblib"
    joblib.dump(selected["pipeline"], candidate_path)
    reloaded = joblib.load(candidate_path)
    selected_score_type = (
        "spam_probability"
        if selected["scores_are_probabilities"]
        else "decision_function"
    )
    if not np.array_equal(
        predict_with_threshold(
            selected["pipeline"],
            test_messages[: min(2, len(test_messages))],
            selected["validation_metrics"]["threshold"],
            selected_score_type,
        ),
        predict_with_threshold(
            reloaded,
            test_messages[: min(2, len(test_messages))],
            selected["validation_metrics"]["threshold"],
            selected_score_type,
        ),
    ):
        raise RuntimeError("Reloaded candidate predictions differ from the fitted pipeline.")

    comparison_rows: list[dict[str, Any]] = []
    confusion_rows: list[dict[str, Any]] = []
    error_rows: list[dict[str, Any]] = []
    detailed_results: dict[str, Any] = {}
    for variant, result in fitted.items():
        pipeline = result["pipeline"]
        test_scores, probability_scores = _prediction_scores(pipeline, test_messages)
        threshold = result["validation_metrics"]["threshold"]
        test_predictions = (test_scores >= threshold).astype(int).tolist()
        test_metrics = _score_predictions(y_test, test_predictions, len(y_test))
        test_metrics["by_category_and_script"] = _evaluate_groups(
            test_rows, y_test, test_predictions
        )
        detailed_results[variant] = {
            "title": result["title"],
            "regularization_C": result["regularization"],
            "validation": result["validation_metrics"],
            "test": test_metrics,
            "test_scores_are_probabilities": probability_scores,
            "selected": variant == selected_variant,
        }
        comparison_rows.append(
            {
                "model": variant,
                "label_task": "spam_vs_ham",
                "selected": variant == selected_variant,
                "regularization_C": result["regularization"],
                "threshold": threshold,
                **{
                    f"validation_{metric}": result["validation_metrics"][metric]
                    for metric in (
                        "sample_count",
                        "accuracy",
                        "precision",
                        "recall",
                        "f1",
                        "false_positive_rate",
                        "false_positives",
                        "false_negatives",
                    )
                },
                **{
                    f"test_{metric}": test_metrics[metric]
                    for metric in (
                        "sample_count",
                        "accuracy",
                        "precision",
                        "recall",
                        "f1",
                        "false_positive_rate",
                        "false_positives",
                        "false_negatives",
                    )
                },
            }
        )
        _append_confusion(
            confusion_rows, variant, "test", test_metrics["confusion_matrix"]
        )
        for index, row in enumerate(test_rows):
            if test_predictions[index] != y_test[index]:
                error_rows.append(
                    _error_row(
                        variant,
                        row,
                        y_test[index],
                        test_predictions[index],
                        float(test_scores[index]),
                        threshold,
                        probability_scores,
                    )
                )

    baseline_model, baseline_info = _load_compatible_baseline()
    baseline_metrics = None
    if baseline_model is not None:
        baseline_metrics, baseline_predictions = _evaluate_baseline(
            baseline_model, test_rows, y_test
        )
        comparison_rows.append(
            {
                "model": "existing_sms_spam_baseline",
                "label_task": "spam_vs_ham",
                "selected": False,
                "regularization_C": "",
                "threshold": "",
                "validation_sample_count": "",
                "validation_accuracy": "",
                "validation_precision": "",
                "validation_recall": "",
                "validation_f1": "",
                "validation_false_positive_rate": "",
                "validation_false_positives": "",
                "validation_false_negatives": "",
                **{
                    f"test_{metric}": baseline_metrics[metric]
                    for metric in (
                        "sample_count",
                        "accuracy",
                        "precision",
                        "recall",
                        "f1",
                        "false_positive_rate",
                        "false_positives",
                        "false_negatives",
                    )
                },
            }
        )
        _append_confusion(
            confusion_rows,
            "existing_sms_spam_baseline",
            "test",
            baseline_metrics["confusion_matrix"],
        )
        for index, row in enumerate(test_rows):
            if baseline_predictions[index] != y_test[index]:
                error_rows.append(
                    _error_row(
                        "existing_sms_spam_baseline",
                        row,
                        y_test[index],
                        baseline_predictions[index],
                        None,
                        None,
                        False,
                    )
                )

    incompatible_baselines = [
        {
            "path": "ml/models/three_class_model.joblib",
            "classes": ["Legitimate", "General Spam", "Scam / Fraud"],
            "reason": "three-class safety/spam/scam meanings do not match binary spam/ham labels",
        },
        {
            "path": "ml/models/multilingual_v2/candidate.joblib",
            "classes": ["Legitimate", "Scam / Fraud"],
            "reason": "verified-scams task does not match spam/ham labels; no direct comparison",
        },
    ]
    manifest = {
        "model_name": f"marathi_v3_{selected_variant}",
        "model_task": "experimental Marathi spam-versus-ham classification",
        "label_meanings": {"0": "ham (dataset label)", "1": "spam (dataset label)"},
        "fraud_label_verified": False,
        "selected_variant": selected_variant,
        "input": "NFC-normalized message text only",
        "feature_configuration": {
            "word": {
                "analyzer": "word",
                "ngram_range": [1, 2],
                "min_df": 2,
                "sublinear_tf": True,
            },
            "character": {
                "analyzer": "char",
                "ngram_range": [2, 5],
                "min_df": 2,
                "sublinear_tf": True,
            },
        },
        "hyperparameters": {
            "classifier": selected["classifier"],
            "regularization_C": selected["regularization"],
            "class_weight": "balanced",
            "max_iter": 2000 if selected["classifier"] == "logistic_regression" else None,
        },
        "spam_threshold": selected["validation_metrics"]["threshold"],
        "threshold_type": selected_score_type,
        "prediction_rule": (
            "Predict spam when the pipeline's positive-class probability or "
            "decision_function score meets/exceeds spam_threshold."
        ),
        "threshold_tuned_on": "grouped validation partition only",
        "training_dataset": "datasets/raw/marathi_sms_spam.csv",
        "dataset_provenance": {
            "split_strategy": preparation.get("grouping", {}).get("split_strategy"),
            "training_rows": len(train_rows),
            "validation_rows": len(validation_rows),
            "test_rows": len(test_rows),
            "real_world_independent_test_available": False,
            "synthetic_template_data_likely": True,
        },
        "evaluation_limitations": [
            "Dataset labels are spam/ham, not independently verified scam/legitimate labels.",
            "Several spam categories include advertising or ambiguous financial promotions.",
            "Data appears likely synthetic/template-generated; results do not establish real-world performance.",
            "The held-out test is not a genuinely independent real-world test set.",
            "The supplied test partition has no Romanized Marathi examples; Romanized test performance is unavailable.",
        ],
        "training_date": date.today().isoformat(),
        "test_used_for_model_selection": False,
        "existing_flask_or_android_files_modified": False,
    }
    _json_write(MODEL_DIR / "manifest.json", manifest)

    baseline_status = {
        **baseline_info,
        "metrics": baseline_metrics,
        "incompatible_baselines_not_compared": incompatible_baselines,
    }
    report = {
        "label_task": "experimental spam-versus-ham detection; not verified scam detection",
        "selection_policy": (
            "Validation only: maximize spam recall, then spam precision, F1, "
            "and minimize false-positive rate."
        ),
        "selected_candidate": manifest,
        "partition_counts": {
            name: len(values) for name, values in split_rows.items()
        },
        "partition_class_counts": {
            name: dict(sorted(Counter(row["label"].casefold() for row in values).items()))
            for name, values in split_rows.items()
        },
        "script_evaluation_coverage": {
            "dataset": dict(
                sorted(Counter(row.get("script", "") for values in split_rows.values() for row in values).items())
            ),
            "by_partition": {
                name: dict(sorted(Counter(row.get("script", "") for row in values).items()))
                for name, values in split_rows.items()
            },
            "roman_test_metrics_available": any(
                row.get("script", "").casefold() == "roman" for row in test_rows
            ),
        },
        "candidate_results": detailed_results,
        "existing_baseline": baseline_status,
        "comparison_to_compatible_baseline": {
            "accuracy_increased": (
                detailed_results[selected_variant]["test"]["accuracy"]
                > baseline_metrics["accuracy"]
                if baseline_metrics
                else None
            ),
            "test_accuracy_increased": (
                detailed_results[selected_variant]["test"]["accuracy"]
                > baseline_metrics["accuracy"]
                if baseline_metrics
                else None
            ),
            "test_spam_recall_increased": (
                detailed_results[selected_variant]["test"]["recall"]
                > baseline_metrics["recall"]
                if baseline_metrics
                else None
            ),
        },
        "test_reservation": {
            "used_for_training": False,
            "used_for_threshold_or_candidate_selection": False,
            "used_for_final_reporting_only": True,
        },
        "safe_to_integrate": False,
        "integration_recommendation": (
            "Keep experimental; do not integrate as a scam detector without "
            "reviewed fraud labels and independent real-world evaluation."
        ),
    }
    _json_write(REPORT_DIR / "training_report.json", report)
    comparison_columns = list(
        dict.fromkeys(key for row in comparison_rows for key in row)
    )
    _write_csv(REPORT_DIR / "model_comparison.csv", comparison_rows, comparison_columns)
    _write_csv(
        REPORT_DIR / "confusion_matrix.csv",
        confusion_rows,
        ["model", "partition", "true_label", "predicted_label", "count"],
    )
    _write_csv(
        REPORT_DIR / "error_analysis.csv",
        error_rows,
        [
            "model",
            "id",
            "actual_label",
            "predicted_label",
            "score",
            "threshold",
            "score_type",
            "category",
            "script",
            "template_id",
            "split_group",
            "text",
        ],
    )
    return report


def _append_confusion(
    output: list[dict[str, Any]], model: str, partition: str, matrix: dict[str, Any]
) -> None:
    for actual_index, actual_label in enumerate(("ham", "spam")):
        for predicted_index, predicted_label in enumerate(("ham", "spam")):
            output.append(
                {
                    "model": model,
                    "partition": partition,
                    "true_label": actual_label,
                    "predicted_label": predicted_label,
                    "count": matrix["matrix"][actual_index][predicted_index],
                }
            )


def _error_row(
    model: str,
    row: dict[str, str],
    actual: int,
    predicted: int,
    score: float | None,
    threshold: float | None,
    probability_scores: bool,
) -> dict[str, Any]:
    return {
        "model": model,
        "id": row.get("id", ""),
        "actual_label": "spam" if actual else "ham",
        "predicted_label": "spam" if predicted else "ham",
        "score": "" if score is None else score,
        "threshold": "" if threshold is None else threshold,
        "score_type": "spam_probability" if probability_scores else "decision_function",
        "category": row.get("category", ""),
        "script": row.get("script", ""),
        "template_id": row.get("template_id", ""),
        "split_group": row.get("split_group", ""),
        "text": row.get("text", ""),
    }


def main() -> None:
    report = train_and_evaluate()
    print(json.dumps({
        "selected_candidate": report["selected_candidate"]["model_name"],
        "baseline_status": report["existing_baseline"]["status"],
        "safe_to_integrate": report["safe_to_integrate"],
    }, ensure_ascii=False, indent=2))
    print(f"Training report: {REPORT_DIR / 'training_report.json'}")
    print(f"Candidate artifacts: {MODEL_DIR}")


if __name__ == "__main__":
    main()
