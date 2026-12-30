import argparse
import json
from collections import Counter, defaultdict
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
from sklearn.metrics import (
    accuracy_score,
    confusion_matrix,
    f1_score,
    precision_score,
    recall_score,
)

from multilingual_candidate_utils import (
    BASE_DIR,
    MODEL_DIR,
    PREPARED_SEED_PATH,
    grouped_train_validation,
    load_scam_data,
    normalize_language,
    normalize_text,
)


INPUT_PATH = BASE_DIR / "datasets" / "evaluation" / "independent_messages.csv"
OUTPUT_DIR = BASE_DIR / "reports" / "multilingual_v2" / "independent_evaluation"
BASELINE_MODEL_PATH = (
    BASE_DIR / "ml" / "models"
    / "three_class_multilingual_experimental_model.joblib"
)
BASELINE_VECTORIZER_PATH = (
    BASE_DIR / "ml" / "models"
    / "three_class_multilingual_experimental_vectorizer.joblib"
)
DEFAULT_SAFE_LABELS = {"safe", "legitimate"}
DEFAULT_SCAM_LABELS = {"scam", "scam/fraud", "scam / fraud"}
REQUIRED_COLUMNS = ("text", "label", "language")


def canonical_label(value):
    return " ".join(str(value).strip().casefold().split())


def parse_labels(values, defaults):
    if values is None:
        return defaults
    labels = {canonical_label(value) for value in values}
    if not labels or "" in labels:
        raise ValueError("Safe/scam label mappings cannot be empty.")
    return labels


def count_values(frame, column):
    if column not in frame.columns:
        return {}
    values = frame[column].astype("string").fillna("<MISSING>")
    return {str(key): int(count) for key, count in values.value_counts().items()}


def read_and_prepare(path, safe_labels, scam_labels, column_names):
    if not path.is_file():
        raise FileNotFoundError(f"Independent evaluation CSV not found: {path}")

    frame = pd.read_csv(path, encoding="utf-8-sig", dtype="string")
    required_columns = (
        column_names["text"],
        column_names["label"],
        column_names["language"],
    )
    missing_columns = [
        column for column in required_columns if column not in frame.columns
    ]
    if missing_columns:
        raise ValueError(
            "Independent CSV is missing required columns "
            f"{missing_columns}; found {frame.columns.tolist()}."
        )
    original_missing_counts = {
        str(column): int(count) for column, count in frame.isna().sum().items()
    }

    scenario_column = column_names["scenario"]
    has_scenario = bool(scenario_column and scenario_column in frame.columns)
    if safe_labels.intersection(scam_labels):
        raise ValueError("Safe-label and scam-label mappings overlap.")

    frame = frame.copy()
    frame["source_row"] = np.arange(2, len(frame) + 2)
    frame["scenario_id"] = (
        frame[scenario_column].astype("string").fillna("").str.strip()
        if has_scenario
        else pd.Series("", index=frame.index, dtype="string")
    )
    frame["language"] = frame[column_names["language"]].map(
        lambda value: normalize_language(value) if pd.notna(value) else ""
    ).astype("string")
    frame["text"] = frame[column_names["text"]].astype("string").fillna("")
    frame["label_raw"] = frame[column_names["label"]].astype("string").fillna("")
    frame["_text_key"] = frame["text"].map(normalize_text)
    frame["_label_key"] = frame["label_raw"].map(canonical_label)

    mapped = {}
    for label in safe_labels:
        mapped[label] = 0
    for label in scam_labels:
        mapped[label] = 1
    frame["_target"] = frame["_label_key"].map(mapped)

    label_values_by_text = defaultdict(set)
    for _, row in frame.iterrows():
        text_key = row["_text_key"]
        if not text_key:
            continue
        target = row["_target"]
        label_value = (
            f"mapped:{int(target)}"
            if pd.notna(target)
            else f"unmapped:{row['_label_key']}"
        )
        label_values_by_text[text_key].add(label_value)
    conflicting_texts = {
        text for text, values in label_values_by_text.items() if len(values) > 1
    }

    duplicate_counts = Counter(
        key for key in frame["_text_key"] if key
    )
    duplicate_texts = {
        text for text, count in duplicate_counts.items() if count > 1
    }
    reasons = []
    seen_eligible_texts = set()
    for _, row in frame.iterrows():
        row_reasons = []
        if not row["_text_key"]:
            row_reasons.append("missing_or_empty_text")
        if not row["_label_key"]:
            row_reasons.append("missing_or_empty_label")
        if not row["language"]:
            row_reasons.append("missing_or_empty_language")
        if row["_label_key"] and pd.isna(row["_target"]):
            row_reasons.append(f"unmapped_label:{row['_label_key']}")
        if row["_text_key"] in conflicting_texts:
            row_reasons.append("conflicting_labels_for_normalized_text")
        if (
            row["_text_key"]
            and row["_text_key"] not in conflicting_texts
            and not row_reasons
        ):
            if row["_text_key"] in seen_eligible_texts:
                row_reasons.append("duplicate_same_label_text")
            else:
                seen_eligible_texts.add(row["_text_key"])
        reasons.append(";".join(row_reasons))
    frame["exclusion_reason"] = pd.Series(
        reasons, index=frame.index, dtype="string"
    )
    eligible = frame[frame["exclusion_reason"].eq("")].copy()
    eligible["target"] = eligible["_target"].astype(int)
    excluded = frame[frame["exclusion_reason"].ne("")].copy()

    required_missing = {}
    for key in ("text", "label", "language"):
        column = column_names[key]
        values = frame[column].astype("string")
        required_missing[column] = int(
            (values.isna() | values.fillna("").str.strip().eq("")).sum()
        )
    audit = {
        "input_path": str(path),
        "encoding": "UTF-8",
        "rows_before_cleaning": int(len(frame)),
        "rows_eligible_for_both_models": int(len(eligible)),
        "rows_excluded": int(len(excluded)),
        "required_missing_or_empty_values": required_missing,
        "missing_values_by_column": original_missing_counts,
        "duplicate_normalized_text_groups": int(len(duplicate_texts)),
        "duplicate_rows_beyond_first": int(
            sum(count - 1 for count in duplicate_counts.values() if count > 1)
        ),
        "conflicting_normalized_text_groups": int(len(conflicting_texts)),
        "same_label_duplicate_rows_excluded": int(
            excluded["exclusion_reason"]
            .str.contains(
                "duplicate_same_label_text", regex=False, na=False
            )
            .sum()
        ),
        "unmapped_label_counts": {
            label: int(count)
            for label, count in frame.loc[
                frame["_target"].isna(), "_label_key"
            ].value_counts().items()
        },
        "raw_label_counts": count_values(frame, column_names["label"]),
        "eligible_label_counts": {
            "legitimate": int((eligible["target"] == 0).sum()),
            "scam": int((eligible["target"] == 1).sum()),
        },
        "eligible_language_counts": count_values(eligible, "language"),
        "scenario_id_column_present": has_scenario,
        "eligible_rows_missing_scenario_id": int(
            eligible["scenario_id"].eq("").sum()
        ),
        "eligible_scenario_id_count": int(
            eligible.loc[eligible["scenario_id"].ne(""), "scenario_id"].nunique()
        ),
        "label_mapping": {
            "legitimate": sorted(safe_labels),
            "scam": sorted(scam_labels),
            "spam_ham_conversion": False,
        },
        "eligible_source_counts": (
            count_values(eligible, "source")
            if "source" in eligible.columns
            else None
        ),
        "eligible_data_type_counts": (
            count_values(eligible, "data_type")
            if "data_type" in eligible.columns
            else None
        ),
    }
    return frame, eligible, excluded, audit


def overlap_counts(test_keys, test_frame, source_frame, source_text_column):
    keys = source_frame[source_text_column].dropna().map(normalize_text)
    keys = keys[keys.ne("")]
    overlapping = set(keys).intersection(test_keys)
    test_overlap_rows = int(
        test_frame["_text_key"].isin(overlapping).sum()
    )
    return {
        "source_rows": int(len(source_frame)),
        "test_rows_with_exact_normalized_text_overlap": test_overlap_rows,
        "unique_overlapping_texts": int(len(overlapping)),
    }


def audit_training_overlap(eligible):
    test_keys = set(eligible["_text_key"])
    inputs = []

    experimental_path = (
        BASE_DIR / "datasets" / "processed"
        / "combined_scam_dataset_3class_experimental.csv"
    )
    experimental = pd.read_csv(experimental_path, encoding="utf-8-sig")
    if not {"message", "split"}.issubset(experimental.columns):
        raise ValueError(
            f"Unexpected experimental training schema in {experimental_path}."
        )
    for split in ("train", "validation"):
        rows = experimental[experimental["split"] == split]
        inputs.append(
            (
                f"experimental_{split}",
                rows,
                "message",
            )
        )

    candidate_base = load_scam_data()
    candidate_train, candidate_validation = grouped_train_validation(candidate_base)
    inputs.extend(
        [
            ("candidate_base_training", candidate_train, "text"),
            ("candidate_grouped_validation", candidate_validation, "text"),
        ]
    )
    if PREPARED_SEED_PATH.is_file():
        seed = pd.read_csv(PREPARED_SEED_PATH, encoding="utf-8-sig")
        if "text" not in seed.columns:
            raise ValueError(f"Prepared candidate seed has no text column: {PREPARED_SEED_PATH}")
        inputs.append(("candidate_synthetic_seed_training", seed, "text"))

    return {
        name: overlap_counts(test_keys, eligible, rows, text_column)
        for name, rows, text_column in inputs
    }


def metrics(y_true, y_pred):
    tn, fp, fn, tp = confusion_matrix(y_true, y_pred, labels=[0, 1]).ravel()
    return {
        "rows": int(len(y_true)),
        "accuracy": float(accuracy_score(y_true, y_pred)),
        "scam_precision": float(precision_score(y_true, y_pred, zero_division=0)),
        "scam_recall": float(recall_score(y_true, y_pred, zero_division=0)),
        "scam_f1": float(f1_score(y_true, y_pred, zero_division=0)),
        "false_positives": int(fp),
        "false_negatives": int(fn),
        "confusion_matrix_labels_0_1": [[int(tn), int(fp)], [int(fn), int(tp)]],
    }


def grouped_metrics(frame, prediction_column):
    results = {}
    for language, rows in frame.groupby("language", dropna=False):
        results[str(language)] = metrics(
            rows["target"].to_numpy(dtype=int),
            rows[prediction_column].to_numpy(dtype=int),
        )
    return results


def run_evaluation(input_path, output_dir, safe_labels, scam_labels, columns):
    frame, eligible, excluded, audit = read_and_prepare(
        input_path, safe_labels, scam_labels, columns
    )
    overlaps = audit_training_overlap(eligible)
    audit["exact_text_overlap_with_model_data"] = overlaps
    audit["provenance_limitations"] = []
    if not columns["scenario"] or columns["scenario"] not in frame.columns:
        audit["provenance_limitations"].append(
            "No scenario_id column was present; predictions include an empty scenario_id."
        )
    if "source" not in frame.columns or "data_type" not in frame.columns:
        audit["provenance_limitations"].append(
            "The input has no source and/or data_type metadata, so real-message "
            "provenance cannot be independently verified."
        )
    elif frame["data_type"].fillna("").astype(str).str.strip().str.casefold().isin(
        {"", "unknown", "unspecified", "<missing>"}
    ).any():
        audit["provenance_limitations"].append(
            "Some data_type values are missing, unknown, or unspecified; "
            "real-message provenance cannot be independently verified for them."
        )
    audit["provenance_limitations"].append(
        "Overlap detection compares exact text after Unicode NFKC, case-folding, "
        "and whitespace normalization; it does not detect paraphrases."
    )
    if any(
        result["test_rows_with_exact_normalized_text_overlap"] > 0
        for result in overlaps.values()
    ):
        audit["provenance_limitations"].append(
            "One or more eligible messages exactly overlap model training or "
            "validation text after Unicode/whitespace normalization."
        )

    output_dir.mkdir(parents=True, exist_ok=True)
    (output_dir / "dataset_audit.json").write_text(
        json.dumps(audit, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    excluded.to_csv(output_dir / "excluded_rows.csv", index=False, encoding="utf-8")
    if eligible.empty:
        raise ValueError(
            "No eligible messages remain after input validation; no evaluation "
            "metrics were produced. See dataset_audit.json and excluded_rows.csv."
        )
    if eligible["target"].nunique() != 2:
        raise ValueError(
            "Evaluation requires at least one eligible legitimate row and one "
            "eligible scam row; no evaluation metrics were produced. See "
            "dataset_audit.json and excluded_rows.csv."
        )

    baseline = joblib.load(BASELINE_MODEL_PATH)
    vectorizer = joblib.load(BASELINE_VECTORIZER_PATH)
    baseline_classes = set(np.asarray(baseline.classes_).tolist())
    if baseline_classes != {0, 1, 2}:
        raise ValueError(
            f"Unexpected experimental model classes: {sorted(baseline_classes)}"
        )
    baseline_predicted_classes = baseline.predict(
        vectorizer.transform(eligible["text"].astype(str))
    )
    eligible["experimental_prediction"] = (
        np.asarray(baseline_predicted_classes) == 2
    ).astype(int)

    manifest_path = MODEL_DIR / "manifest.json"
    candidate_path = MODEL_DIR / "candidate.joblib"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if manifest.get("version") != "multilingual_v2":
        raise ValueError(f"Unexpected candidate manifest version: {manifest.get('version')}")
    candidate = joblib.load(candidate_path)
    threshold = float(manifest["scam_threshold"])
    if not 0 <= threshold <= 1:
        raise ValueError(f"Invalid candidate threshold in manifest: {threshold}")
    candidate_classes = set(
        np.asarray(candidate.named_steps["classifier"].classes_).tolist()
    )
    if candidate_classes != {0, 1}:
        raise ValueError(f"Unexpected candidate classes: {sorted(candidate_classes)}")
    scam_column = list(candidate.named_steps["classifier"].classes_).index(1)
    candidate_probabilities = candidate.predict_proba(
        eligible["text"].astype(str)
    )[:, scam_column]
    eligible["candidate_scam_score"] = candidate_probabilities
    eligible["candidate_prediction"] = (
        candidate_probabilities >= threshold
    ).astype(int)

    if not (
        len(eligible["experimental_prediction"])
        == len(eligible["candidate_prediction"])
        == len(eligible)
    ):
        raise RuntimeError("Model predictions are not aligned to the same eligible rows.")

    y_true = eligible["target"].to_numpy(dtype=int)
    report = {
        "input_path": str(input_path),
        "eligible_rows_evaluated_by_both_models": int(len(eligible)),
        "target_mapping": audit["label_mapping"],
        "experimental_classifier": {
            "artifact": str(BASELINE_MODEL_PATH.relative_to(BASE_DIR)),
            "preprocessing_artifact": str(
                BASELINE_VECTORIZER_PATH.relative_to(BASE_DIR)
            ),
            "preprocessing": (
                "Loaded fitted TfidfVectorizer.transform(); lowercase=True, "
                "word ngrams (1, 2), max_features=50000, sublinear_tf=True."
            ),
            "decision": "Scam only when the existing 3-class predict result is class 2.",
            "metrics": {},
        },
        "multilingual_v2_candidate": {
            "artifact": str(candidate_path.relative_to(BASE_DIR)),
            "preprocessing": (
                "Loaded fitted candidate Pipeline; text-only TF-IDF and LogisticRegression."
            ),
            "decision_threshold": threshold,
            "threshold_source": "manifest.json; not retuned on independent test data",
            "metrics": {},
        },
        "sample_counts": audit,
        "read_only": {
            "models_retrained": False,
            "thresholds_tuned": False,
            "model_artifacts_modified": False,
            "flask_android_or_api_modified": False,
        },
    }
    for key, prediction_column in (
        ("experimental_classifier", "experimental_prediction"),
        ("multilingual_v2_candidate", "candidate_prediction"),
    ):
        report[key]["metrics"] = {
            "overall": metrics(
                y_true, eligible[prediction_column].to_numpy(dtype=int)
            ),
            "by_language": grouped_metrics(eligible, prediction_column),
        }

    prediction_columns = [
        "source_row",
        "scenario_id",
        "language",
        "text",
        "label_raw",
        "target",
        "experimental_prediction",
        "candidate_prediction",
        "candidate_scam_score",
    ]
    if "source" in eligible.columns:
        prediction_columns.append("source")
    if "data_type" in eligible.columns:
        prediction_columns.append("data_type")
    eligible[prediction_columns].to_csv(
        output_dir / "predictions.csv", index=False, encoding="utf-8"
    )

    error_rows = []
    for model_name, prediction_column in (
        ("existing_experimental_multilingual", "experimental_prediction"),
        ("multilingual_v2_candidate", "candidate_prediction"),
    ):
        incorrect = eligible[eligible[prediction_column] != eligible["target"]]
        for row in incorrect.itertuples(index=False):
            error_rows.append(
                {
                    "model": model_name,
                    "source_row": row.source_row,
                    "scenario_id": row.scenario_id,
                    "language": row.language,
                    "text": row.text,
                    "label": row.label_raw,
                    "true_target": int(row.target),
                    "predicted_target": int(getattr(row, prediction_column)),
                    "candidate_scam_score": float(row.candidate_scam_score),
                }
            )
    pd.DataFrame(
        error_rows,
        columns=[
            "model",
            "source_row",
            "scenario_id",
            "language",
            "text",
            "label",
            "true_target",
            "predicted_target",
            "candidate_scam_score",
        ],
    ).to_csv(output_dir / "errors.csv", index=False, encoding="utf-8")
    (output_dir / "evaluation_report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    print(f"Eligible rows evaluated by both models: {len(eligible)}")
    print(f"Excluded rows: {len(excluded)}")
    print(f"Candidate threshold from manifest: {threshold}")
    for model_name in ("experimental_classifier", "multilingual_v2_candidate"):
        print(f"\n{model_name}:")
        print(json.dumps(report[model_name]["metrics"], ensure_ascii=False, indent=2))
    print(f"\nEvaluation report: {output_dir / 'evaluation_report.json'}")
    print(f"Predictions: {output_dir / 'predictions.csv'}")
    print(f"Errors: {output_dir / 'errors.csv'}")
    print(f"Excluded rows: {output_dir / 'excluded_rows.csv'}")


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Read-only evaluation of the existing multilingual model and candidate."
    )
    parser.add_argument("--input", type=Path, default=INPUT_PATH)
    parser.add_argument("--output-dir", type=Path, default=OUTPUT_DIR)
    parser.add_argument("--text-column", default="text")
    parser.add_argument("--label-column", default="label")
    parser.add_argument("--language-column", default="language")
    parser.add_argument("--scenario-column", default="scenario_id")
    parser.add_argument(
        "--safe-label",
        action="append",
        help="Exact safe/legitimate label; repeat for aliases. Defaults to safe, legitimate.",
    )
    parser.add_argument(
        "--scam-label",
        action="append",
        help="Exact scam label; repeat for aliases. Defaults to scam, scam/fraud.",
    )
    args = parser.parse_args(argv)
    input_path = args.input if args.input.is_absolute() else BASE_DIR / args.input
    output_dir = (
        args.output_dir
        if args.output_dir.is_absolute()
        else BASE_DIR / args.output_dir
    )
    columns = {
        "text": args.text_column,
        "label": args.label_column,
        "language": args.language_column,
        "scenario": args.scenario_column,
    }
    safe_labels = parse_labels(args.safe_label, DEFAULT_SAFE_LABELS)
    scam_labels = parse_labels(args.scam_label, DEFAULT_SCAM_LABELS)
    run_evaluation(input_path, output_dir, safe_labels, scam_labels, columns)


if __name__ == "__main__":
    main()
