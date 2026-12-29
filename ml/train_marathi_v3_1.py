"""Train and evaluate an experimental Marathi spam/ham V3.1 candidate."""

from __future__ import annotations

import csv
import json
from collections import Counter, defaultdict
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

from ml.marathi_v3_text import NFCNormalizer, predict_with_threshold


ROOT = Path(__file__).resolve().parents[1]
DATA_DIR = ROOT / "datasets" / "processed" / "marathi_v3"
REPORT_DIR = ROOT / "reports" / "marathi_v3_1"
MODEL_DIR = ROOT / "ml" / "models" / "marathi_v3_1"
V3_REPORT_DIR = ROOT / "reports" / "marathi_v3"
V3_MODEL_DIR = ROOT / "ml" / "models" / "marathi_v3"
LABELS = {"ham": 0, "spam": 1}
CHAR_NGRAM_RANGES = ((2, 5), (3, 5), (3, 6))
MIN_DF_VALUES = (1, 2, 3)
C_VALUES = (0.1, 0.5, 1, 2, 5, 10)
CLASS_WEIGHTS: tuple[str | None, ...] = (None, "balanced")
THRESHOLDS = tuple(round(float(value), 2) for value in np.arange(0.40, 0.851, 0.05))
RECALL_TARGET = 0.95

V3_FALSE_POSITIVE_OBSERVATIONS = {
    "bank_alert": (
        "Inspected examples are credit/deposit notifications with bank names and "
        "rupee amounts; shared financial vocabulary is a plausible overlap, not "
        "proof of the classifier's internal cause."
    ),
    "school_work": (
        "Inspected examples describe college fees, amounts, and a nearby deadline; "
        "these concrete fee/deadline terms overlap promotional or payment language."
    ),
    "service": (
        "Inspected examples describe an upcoming recharge expiry and a service "
        "continuation action; this resembles urgency/call-to-action wording."
    ),
}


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


def _write_json(path: Path, value: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        json.dumps(value, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )


def _score_predictions(actual: list[int], predicted: list[int]) -> dict[str, Any]:
    matrix = confusion_matrix(actual, predicted, labels=[0, 1])
    tn, fp, fn, tp = (int(value) for value in matrix.ravel())
    return {
        "sample_count": len(actual),
        "accuracy": float(accuracy_score(actual, predicted)),
        "precision": float(precision_score(actual, predicted, zero_division=0)),
        "spam_recall": float(recall_score(actual, predicted, zero_division=0)),
        "f1": float(f1_score(actual, predicted, zero_division=0)),
        "false_positive_rate": float(fp / (tn + fp)) if tn + fp else None,
        "false_negative_rate": float(fn / (fn + tp)) if fn + tp else None,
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


def _threshold_metrics(
    actual: list[int], probabilities: np.ndarray, threshold: float
) -> tuple[dict[str, Any], list[int]]:
    predictions = (
        np.asarray(probabilities, dtype=float) >= threshold
    ).astype(int).tolist()
    return _score_predictions(actual, predictions), predictions


def _select_threshold(
    actual: list[int], probabilities: np.ndarray
) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    candidates: list[dict[str, Any]] = []
    for threshold in THRESHOLDS:
        metrics, _ = _threshold_metrics(actual, probabilities, threshold)
        candidates.append({"threshold": threshold, **metrics})
    selected = max(
        candidates,
        key=lambda result: (
            result["spam_recall"] >= RECALL_TARGET,
            result["precision"],
            -result["false_positive_rate"],
            result["f1"],
            result["spam_recall"],
            -abs(result["threshold"] - 0.60),
        ),
    )
    return selected, candidates


def _feature_configs() -> list[dict[str, Any]]:
    configs: list[dict[str, Any]] = []
    for ngram_range in CHAR_NGRAM_RANGES:
        for min_df in MIN_DF_VALUES:
            configs.append(
                {
                    "feature_kind": "character",
                    "char_ngram_range": ngram_range,
                    "word_ngram_range": None,
                    "min_df": min_df,
                }
            )
    for min_df in MIN_DF_VALUES:
        configs.append(
            {
                "feature_kind": "word",
                "char_ngram_range": None,
                "word_ngram_range": (1, 2),
                "min_df": min_df,
            }
        )
    for min_df in MIN_DF_VALUES:
        configs.append(
            {
                "feature_kind": "word_char",
                "char_ngram_range": (3, 5),
                "word_ngram_range": (1, 2),
                "min_df": min_df,
            }
        )
    return configs


def _make_vectorizer(config: dict[str, Any]) -> Any:
    min_df = config["min_df"]
    if config["feature_kind"] == "character":
        return TfidfVectorizer(
            analyzer="char",
            ngram_range=config["char_ngram_range"],
            min_df=min_df,
            sublinear_tf=True,
        )
    word = TfidfVectorizer(
        analyzer="word",
        ngram_range=(1, 2),
        min_df=min_df,
        sublinear_tf=True,
    )
    if config["feature_kind"] == "word":
        return word
    char = TfidfVectorizer(
        analyzer="char",
        ngram_range=config["char_ngram_range"],
        min_df=min_df,
        sublinear_tf=True,
    )
    return FeatureUnion([("word", word), ("char", char)])


def _candidate_key(result: dict[str, Any]) -> tuple[float, ...]:
    metrics = result["validation_metrics"]
    return (
        float(metrics["spam_recall"] >= RECALL_TARGET),
        metrics["precision"],
        -metrics["false_positive_rate"],
        metrics["f1"],
        metrics["spam_recall"],
        -abs(metrics["threshold"] - 0.60),
    )


def _validate_group_splits(split_rows: dict[str, list[dict[str, str]]]) -> dict[str, Any]:
    group_sets = {
        split: {
            row.get("split_group", "").strip()
            for row in rows
            if row.get("split_group", "").strip()
        }
        for split, rows in split_rows.items()
    }
    template_sets = {
        split: {
            row.get("template_id", "").strip()
            for row in rows
            if row.get("template_id", "").strip()
        }
        for split, rows in split_rows.items()
    }
    group_overlap = {
        f"{left}_vs_{right}": sorted(group_sets[left] & group_sets[right])
        for left, right in (
            ("train", "validation"),
            ("train", "test"),
            ("validation", "test"),
        )
    }
    template_overlap = {
        f"{left}_vs_{right}": sorted(template_sets[left] & template_sets[right])
        for left, right in (
            ("train", "validation"),
            ("train", "test"),
            ("validation", "test"),
        )
    }
    if any(group_overlap.values()) or any(template_overlap.values()):
        raise ValueError(
            "Template/group leakage detected across the prepared partitions; "
            "refusing to train or evaluate."
        )
    return {
        "group_overlap": group_overlap,
        "template_id_overlap": template_overlap,
        "split_reused_without_row_resplitting": True,
    }


def _evaluate_groups(
    rows: list[dict[str, str]], actual: list[int], predicted: list[int]
) -> dict[str, Any]:
    grouped: dict[str, dict[str, list[int]]] = {
        "category": defaultdict(list),
        "script": defaultdict(list),
    }
    for index, row in enumerate(rows):
        for field in grouped:
            grouped[field][row.get(field, "").strip() or "(missing)"].append(index)
    grouped["script"].setdefault("devanagari", [])
    grouped["script"].setdefault("roman", [])
    output: dict[str, Any] = {}
    for field, groups in grouped.items():
        output[field] = {}
        for name, indices in sorted(groups.items()):
            if not indices:
                output[field][name] = {
                    "sample_count": 0,
                    "accuracy": None,
                    "precision": None,
                    "spam_recall": None,
                    "f1": None,
                    "false_positive_rate": None,
                    "false_negative_rate": None,
                    "false_positives": 0,
                    "false_negatives": 0,
                    "status": "not_evaluated_no_test_samples",
                }
                continue
            output[field][name] = _score_predictions(
                [actual[index] for index in indices],
                [predicted[index] for index in indices],
            )
    return output


def _probabilities(model: Any, messages: list[str]) -> np.ndarray | None:
    if callable(getattr(model, "predict_proba", None)):
        classes = list(model.classes_)
        if 1 not in classes:
            raise ValueError("Spam positive class 1 is missing from model classes.")
        return model.predict_proba(messages)[:, classes.index(1)]
    return None


def _error_records(
    model_name: str,
    partition: str,
    rows: list[dict[str, str]],
    actual: list[int],
    predicted: list[int],
    scores: np.ndarray | None,
    threshold: float | None,
) -> list[dict[str, Any]]:
    records: list[dict[str, Any]] = []
    for index, (truth, guess) in enumerate(zip(actual, predicted)):
        if truth == guess:
            continue
        row = rows[index]
        records.append(
            {
                "model": model_name,
                "partition": partition,
                "actual_label": "spam" if truth else "ham",
                "predicted_label": "spam" if guess else "ham",
                "score": "" if scores is None else float(scores[index]),
                "score_type": "spam_probability" if scores is not None else "unavailable",
                "threshold": "" if threshold is None else threshold,
                "id": row.get("id", ""),
                "category": row.get("category", ""),
                "script": row.get("script", ""),
                "template_id": row.get("template_id", ""),
                "text": row.get("text", ""),
            }
        )
    return records


def _historic_v3_false_positive_analysis() -> dict[str, Any]:
    path = V3_REPORT_DIR / "error_analysis.csv"
    rows = _read_rows(path)
    false_positives = [
        row
        for row in rows
        if row.get("model") == "char_logistic_regression"
        and row.get("actual_label") == "ham"
        and row.get("predicted_label") == "spam"
    ]
    by_category: dict[str, list[dict[str, str]]] = defaultdict(list)
    by_script: Counter[str] = Counter()
    for row in false_positives:
        by_category[row.get("category", "(missing)")].append(row)
        by_script[row.get("script", "(missing)")] += 1
    category_summary = {}
    representative_errors: list[dict[str, Any]] = []
    for category, category_rows in sorted(by_category.items()):
        category_summary[category] = {
            "count": len(category_rows),
            "script_counts": dict(
                sorted(Counter(row.get("script", "(missing)") for row in category_rows).items())
            ),
            "observed_text_pattern": V3_FALSE_POSITIVE_OBSERVATIONS.get(
                category,
                "No specific wording explanation recorded; inspect examples manually.",
            ),
        }
        ranked = sorted(
            category_rows,
            key=lambda row: float(row.get("score") or 0.0),
            reverse=True,
        )
        for row in ranked[:3]:
            representative_errors.append(
                {
                    "category": category,
                    "script": row.get("script", ""),
                    "id": row.get("id", ""),
                    "score": float(row["score"]) if row.get("score") else None,
                    "threshold": float(row["threshold"])
                    if row.get("threshold")
                    else None,
                    "text": row.get("text", ""),
                }
            )
    return {
        "source_report": str(path.relative_to(ROOT)),
        "false_positive_count": len(false_positives),
        "grouped_by_category": category_summary,
        "grouped_by_script": dict(sorted(by_script.items())),
        "representative_errors": representative_errors,
        "all_errors_exported_with_scores_where_available": True,
        "interpretation_caveat": (
            "Wording patterns are observations from the message text, not proof "
            "of which features caused a classification."
        ),
    }


def _load_baseline() -> Any:
    path = ROOT / "ml" / "models" / "sms_spam_model.joblib"
    model = joblib.load(path)
    classes = list(model.classes_)
    if set(classes) != {0, 1}:
        raise ValueError(
            f"Compatible spam/ham baseline expected classes [0, 1], got {classes!r}."
        )
    return model


def train_and_evaluate() -> dict[str, Any]:
    split_rows = {
        name: _read_rows(DATA_DIR / f"{name}.csv")
        for name in ("train", "validation", "test")
    }
    if any(not rows for rows in split_rows.values()):
        raise ValueError("All prepared V3 partitions must exist and contain rows.")
    leakage_audit = _validate_group_splits(split_rows)
    for name, rows in split_rows.items():
        if any(row.get("label", "").casefold() not in LABELS for row in rows):
            raise ValueError(f"{name} partition contains a label outside ham/spam.")
        if any(not row.get("text", "").strip() for row in rows):
            raise ValueError(f"{name} partition contains an empty message.")

    train_rows = split_rows["train"]
    validation_rows = split_rows["validation"]
    test_rows = split_rows["test"]
    train_texts = [row["text"] for row in train_rows]
    validation_texts = [row["text"] for row in validation_rows]
    test_texts = [row["text"] for row in test_rows]
    y_train = [LABELS[row["label"].casefold()] for row in train_rows]
    y_validation = [LABELS[row["label"].casefold()] for row in validation_rows]
    y_test = [LABELS[row["label"].casefold()] for row in test_rows]
    if set(y_train) != {0, 1} or set(y_validation) != {0, 1} or set(y_test) != {0, 1}:
        raise ValueError("Each split must contain both ham and spam.")

    experiments = 0
    search_results: list[dict[str, Any]] = []
    best: dict[str, Any] | None = None
    for config in _feature_configs():
        normalizer = NFCNormalizer()
        normalized_train = normalizer.fit_transform(train_texts)
        normalized_validation = normalizer.transform(validation_texts)
        vectorizer = _make_vectorizer(config)
        train_features = vectorizer.fit_transform(normalized_train)
        validation_features = vectorizer.transform(normalized_validation)

        for c_value in C_VALUES:
            for class_weight in CLASS_WEIGHTS:
                experiments += 1
                classifier = LogisticRegression(
                    alpha=1.0 / c_value,
                    max_iter=2000,
                    class_weight=class_weight,
                    random_state=42,
                )
                classifier.fit(train_features, y_train)
                probabilities = classifier.predict_proba(validation_features)[:, 1]
                selected_threshold, _ = _select_threshold(y_validation, probabilities)
                candidate_id = (
                    f"{config['feature_kind']}_char{config['char_ngram_range']}_"
                    f"min{config['min_df']}_C{c_value}_"
                    f"weight-{class_weight or 'none'}"
                )
                result = {
                    "candidate_id": candidate_id,
                    "configuration": {
                        **config,
                        "char_ngram_range": list(config["char_ngram_range"])
                        if config["char_ngram_range"]
                        else None,
                        "word_ngram_range": list(config["word_ngram_range"])
                        if config["word_ngram_range"]
                        else None,
                        "C": c_value,
                        "class_weight": class_weight,
                    },
                    "validation_metrics": selected_threshold,
                }
                search_results.append(result)
                if best is None or _candidate_key(result) > _candidate_key(best["result"]):
                    pipeline = Pipeline(
                        [
                            ("unicode_nfc", normalizer),
                            ("tfidf", vectorizer),
                            ("classifier", classifier),
                        ]
                    )
                    best = {
                        "result": result,
                        "pipeline": pipeline,
                        "threshold": selected_threshold["threshold"],
                        "threshold_comparison": _select_threshold(
                            y_validation, probabilities
                        )[1],
                        "validation_probabilities": probabilities,
                    }

    if best is None:
        raise RuntimeError("The V3.1 experiment grid produced no candidates.")
    selected_result = best["result"]
    selected_config = selected_result["configuration"]
    selected_threshold = float(best["threshold"])
    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    candidate_path = MODEL_DIR / "candidate.joblib"
    joblib.dump(best["pipeline"], candidate_path)
    reloaded = joblib.load(candidate_path)
    smoke_texts = test_texts[: min(2, len(test_texts))]
    smoke_original = predict_with_threshold(
        best["pipeline"], smoke_texts, selected_threshold, "spam_probability"
    )
    smoke_reloaded = predict_with_threshold(
        reloaded, smoke_texts, selected_threshold, "spam_probability"
    )
    if smoke_original != smoke_reloaded:
        raise RuntimeError("Reloaded V3.1 candidate predictions changed.")

    # Freeze all choices before opening the reused V3 test partition.
    new_probabilities = best["pipeline"].predict_proba(test_texts)[:, 1]
    new_test_metrics, new_test_predictions = _threshold_metrics(
        y_test, new_probabilities, selected_threshold
    )
    new_test_metrics["by_category_and_script"] = _evaluate_groups(
        test_rows, y_test, new_test_predictions
    )

    baseline = _load_baseline()
    baseline_raw_predictions = baseline.predict(test_texts)
    baseline_predictions = [int(value) for value in baseline_raw_predictions]
    baseline_probabilities = _probabilities(baseline, test_texts)
    baseline_metrics = _score_predictions(y_test, baseline_predictions)
    baseline_metrics["by_category_and_script"] = _evaluate_groups(
        test_rows, y_test, baseline_predictions
    )

    v3_normalizer = NFCNormalizer()
    v3_vectorizer = TfidfVectorizer(
        analyzer="char",
        ngram_range=(2, 5),
        min_df=2,
        sublinear_tf=True,
    )
    v3_train = v3_vectorizer.fit_transform(v3_normalizer.fit_transform(train_texts))
    v3_classifier = LogisticRegression(
        alpha=0.5,
        max_iter=2000,
        class_weight="balanced",
        random_state=42,
    )
    v3_classifier.fit(v3_train, y_train)
    v3_reference = Pipeline(
        [
            ("unicode_nfc", v3_normalizer),
            ("tfidf", v3_vectorizer),
            ("classifier", v3_classifier),
        ]
    )
    v3_probabilities = v3_reference.predict_proba(test_texts)[:, 1]
    v3_test_metrics, v3_test_predictions = _threshold_metrics(
        y_test, v3_probabilities, 0.45
    )
    v3_test_metrics["by_category_and_script"] = _evaluate_groups(
        test_rows, y_test, v3_test_predictions
    )
    v3_validation_probabilities = v3_reference.predict_proba(validation_texts)[:, 1]
    v3_validation_metrics, _ = _threshold_metrics(
        y_validation, v3_validation_probabilities, 0.45
    )

    historic_fp = _historic_v3_false_positive_analysis()
    all_error_rows: list[dict[str, Any]] = []
    all_error_rows.extend(
        _error_records(
            "existing_sms_spam_baseline",
            "reused_test_diagnostic",
            test_rows,
            y_test,
            baseline_predictions,
            baseline_probabilities,
            None,
        )
    )
    all_error_rows.extend(
        _error_records(
            "marathi_v3_char_logistic_regression",
            "reused_test_diagnostic",
            test_rows,
            y_test,
            v3_test_predictions,
            v3_probabilities,
            0.45,
        )
    )
    all_error_rows.extend(
        _error_records(
            "marathi_v3_1_candidate",
            "reused_test_diagnostic",
            test_rows,
            y_test,
            new_test_predictions,
            new_probabilities,
            selected_threshold,
        )
    )
    historical_rows = _read_rows(V3_REPORT_DIR / "error_analysis.csv")
    for row in historical_rows:
        if (
            row.get("model") == "char_logistic_regression"
            and row.get("actual_label") == "ham"
            and row.get("predicted_label") == "spam"
        ):
            all_error_rows.append(
                {
                    **row,
                    "model": "marathi_v3_char_logistic_regression",
                    "partition": "previous_v3_test_errors_reused",
                    "score_type": "spam_probability",
                }
            )

    comparison_data = [
        {
            "model": "existing_sms_spam_baseline",
            "label_task": "spam_vs_ham",
            "selection_partition": "not_tuned_for_v3_1",
            "threshold": "",
            **{
                f"test_{key}": baseline_metrics[key]
                for key in (
                    "sample_count",
                    "accuracy",
                    "precision",
                    "spam_recall",
                    "f1",
                    "false_positive_rate",
                    "false_negative_rate",
                    "false_positives",
                    "false_negatives",
                )
            },
        },
        {
            "model": "marathi_v3_char_logistic_regression",
            "label_task": "spam_vs_ham",
            "selection_partition": "v3_configuration_recreated",
            "threshold": 0.45,
            **{
                f"validation_{key}": v3_validation_metrics[key]
                for key in ("sample_count", "accuracy", "precision", "spam_recall", "f1")
            },
            **{
                f"test_{key}": v3_test_metrics[key]
                for key in (
                    "sample_count",
                    "accuracy",
                    "precision",
                    "spam_recall",
                    "f1",
                    "false_positive_rate",
                    "false_negative_rate",
                    "false_positives",
                    "false_negatives",
                )
            },
        },
        {
            "model": "marathi_v3_1_candidate",
            "label_task": "spam_vs_ham",
            "selection_partition": "grouped_validation_only",
            "threshold": selected_threshold,
            **{
                f"validation_{key}": selected_result["validation_metrics"][key]
                for key in (
                    "sample_count",
                    "accuracy",
                    "precision",
                    "spam_recall",
                    "f1",
                    "false_positive_rate",
                    "false_negative_rate",
                    "false_positives",
                    "false_negatives",
                )
            },
            **{
                f"test_{key}": new_test_metrics[key]
                for key in (
                    "sample_count",
                    "accuracy",
                    "precision",
                    "spam_recall",
                    "f1",
                    "false_positive_rate",
                    "false_negative_rate",
                    "false_positives",
                    "false_negatives",
                )
            },
        },
    ]
    confusion_rows: list[dict[str, Any]] = []
    for model_name, metrics in (
        ("existing_sms_spam_baseline", baseline_metrics),
        ("marathi_v3_char_logistic_regression", v3_test_metrics),
        ("marathi_v3_1_candidate", new_test_metrics),
    ):
        matrix = metrics["confusion_matrix"]["matrix"]
        for true_index, true_label in enumerate(("ham", "spam")):
            for predicted_index, predicted_label in enumerate(("ham", "spam")):
                confusion_rows.append(
                    {
                        "model": model_name,
                        "partition": "reused_test_diagnostic",
                        "true_label": true_label,
                        "predicted_label": predicted_label,
                        "count": matrix[true_index][predicted_index],
                    }
                )

    manifest = {
        "model_name": "marathi_v3_1_spam_ham_experimental",
        "model_task": "Marathi spam-versus-ham classification; not verified scam detection",
        "label_meanings": {"0": "dataset-labeled ham", "1": "dataset-labeled spam"},
        "fraud_label_verified": False,
        "input": "NFC-normalized message text only",
        "selected_configuration": selected_config,
        "feature_configuration": {
            "word": {
                "analyzer": "word",
                "ngram_range": [1, 2],
                "min_df": selected_config["min_df"]
                if selected_config["feature_kind"] in {"word", "word_char"}
                else None,
                "included": selected_config["feature_kind"] in {"word", "word_char"},
            },
            "character": {
                "analyzer": "char",
                "ngram_range": selected_config["char_ngram_range"],
                "min_df": selected_config["min_df"]
                if selected_config["feature_kind"] in {"character", "word_char"}
                else None,
                "included": selected_config["feature_kind"] in {"character", "word_char"},
            },
        },
        "classifier": {
            "name": "LogisticRegression",
            "C": selected_config["C"],
            "alpha": 1.0 / selected_config["C"],
            "class_weight": selected_config["class_weight"],
            "max_iter": 2000,
        },
        "spam_threshold": selected_threshold,
        "threshold_type": "spam_probability",
        "threshold_selected_on": "template-grouped validation partition only",
        "training_dataset": "datasets/raw/marathi_sms_spam.csv",
        "training_rows": len(train_rows),
        "validation_rows": len(validation_rows),
        "test_rows": len(test_rows),
        "template_leakage": leakage_audit,
        "test_evaluation_note": (
            "V3 test outcomes have already been inspected. This V3.1 test evaluation "
            "reuses those diagnostic messages and is not a completely fresh final test."
        ),
        "real_world_independent_test_available": False,
        "evaluation_limitations": [
            "Dataset labels are spam/ham, not verified scam/legitimate labels.",
            "The data is likely template-generated; reported metrics are not independent real-world accuracy.",
            "The V3 test partition was inspected during V3 and is reused here diagnostically.",
            "The test partition has no Romanized examples, so Romanized test performance is unavailable.",
        ],
        "training_date": date.today().isoformat(),
    }
    _write_json(MODEL_DIR / "manifest.json", manifest)
    _write_json(REPORT_DIR / "manifest.json", manifest)

    report = {
        "task": "experimental Marathi spam-versus-ham classification",
        "number_of_search_experiments": experiments,
        "feature_configurations": len(_feature_configs()),
        "C_values": list(C_VALUES),
        "min_df_values": list(MIN_DF_VALUES),
        "class_weights": list(CLASS_WEIGHTS),
        "character_ngram_ranges_compared": [list(value) for value in CHAR_NGRAM_RANGES],
        "threshold_values": list(THRESHOLDS),
        "selection_policy": (
            "Validation only: first prefer spam recall >= 95% if feasible, then "
            "precision, lower false-positive rate, F1, and recall."
        ),
        "selected_candidate": {
            "candidate_id": selected_result["candidate_id"],
            "configuration": selected_config,
            "threshold": selected_threshold,
            "validation_metrics": selected_result["validation_metrics"],
        },
        "experiment_results_validation": search_results,
        "threshold_comparison": best["threshold_comparison"],
        "test_results": {
            "reuse_disclosure": manifest["test_evaluation_note"],
            "existing_sms_spam_baseline": baseline_metrics,
            "marathi_v3_char_logistic_regression_recreated": v3_test_metrics,
            "marathi_v3_1_candidate": new_test_metrics,
        },
        "relative_test_change_vs_v3_char_logistic_regression": {
            metric: new_test_metrics[metric] - v3_test_metrics[metric]
            for metric in ("accuracy", "precision", "spam_recall", "f1")
        },
        "v3_false_positive_analysis": historic_fp,
        "scripts": {
            "train": dict(sorted(Counter(row.get("script", "") for row in train_rows).items())),
            "validation": dict(sorted(Counter(row.get("script", "") for row in validation_rows).items())),
            "test": dict(sorted(Counter(row.get("script", "") for row in test_rows).items())),
            "roman_test_metrics_available": any(
                row.get("script", "").casefold() == "roman" for row in test_rows
            ),
            "test_by_script": {
                "baseline": baseline_metrics["by_category_and_script"]["script"],
                "v3_char_logistic_regression": v3_test_metrics[
                    "by_category_and_script"
                ]["script"],
                "v3_1_candidate": new_test_metrics["by_category_and_script"]["script"],
            },
        },
        "safe_to_integrate": False,
        "integration_recommendation": (
            "Keep experimental until evaluated on fresh, independently reviewed "
            "messages, including Romanized Marathi."
        ),
        "existing_flask_android_or_v3_artifacts_modified": False,
    }

    _write_json(REPORT_DIR / "training_report.json", report)
    _write_csv(
        REPORT_DIR / "threshold_comparison.csv",
        best["threshold_comparison"],
        [
            "threshold",
            "sample_count",
            "accuracy",
            "precision",
            "spam_recall",
            "f1",
            "false_positive_rate",
            "false_negative_rate",
            "false_positives",
            "false_negatives",
        ],
    )
    comparison_columns = list(
        dict.fromkeys(key for row in comparison_data for key in row)
    )
    _write_csv(REPORT_DIR / "model_comparison.csv", comparison_data, comparison_columns)
    _write_csv(
        REPORT_DIR / "confusion_matrix.csv",
        confusion_rows,
        ["model", "partition", "true_label", "predicted_label", "count"],
    )
    _write_csv(
        REPORT_DIR / "error_analysis.csv",
        all_error_rows,
        [
            "model",
            "partition",
            "actual_label",
            "predicted_label",
            "score",
            "score_type",
            "threshold",
            "id",
            "category",
            "script",
            "template_id",
            "text",
        ],
    )
    return report


def main() -> None:
    report = train_and_evaluate()
    selected = report["selected_candidate"]
    print(
        json.dumps(
            {
                "experiments": report["number_of_search_experiments"],
                "selected_candidate": selected["candidate_id"],
                "threshold": selected["threshold"],
                "validation_metrics": selected["validation_metrics"],
                "test_metrics": report["test_results"]["marathi_v3_1_candidate"],
            },
            ensure_ascii=False,
            indent=2,
        )
    )


if __name__ == "__main__":
    main()
