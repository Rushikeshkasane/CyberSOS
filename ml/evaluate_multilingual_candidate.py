import json
import re
import sys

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
    REPORT_DIR,
    load_scam_data,
    normalize_text,
)
sys.path.insert(0, str(BASE_DIR))
from backend.portable_predictor import PortablePredictor


RULES = (
    (
        "Mentions sensitive credentials",
        r"\b(?:otp|one[- ]time password|password|pin|cvv)\b",
    ),
    (
        "Uses urgency or account-threat language",
        r"\b(?:urgent|immediately|act now|suspended|blocked|verify now)\b",
    ),
    ("Contains a web link", r"(?:https?://|www\.)"),
    (
        "Mentions a prize or reward",
        r"\b(?:prize|winner|claim|reward|cash|gift card)\b",
    ),
    (
        "Mentions a money transfer or fee",
        r"\b(?:send money|wire transfer|pay a fee|bank transfer)\b",
    ),
)


def indicators_for(message):
    return [
        explanation
        for explanation, pattern in RULES
        if re.search(pattern, message, flags=re.IGNORECASE)
    ]


def classification_metrics(y_true, y_pred):
    tn, fp, fn, tp = confusion_matrix(y_true, y_pred, labels=[0, 1]).ravel()
    total = tn + fp + fn + tp
    return {
        "rows": int(total),
        "accuracy": float(accuracy_score(y_true, y_pred)) if total else None,
        "scam_precision": float(precision_score(y_true, y_pred, zero_division=0))
        if total
        else None,
        "scam_recall": float(recall_score(y_true, y_pred, zero_division=0))
        if total
        else None,
        "scam_f1": float(f1_score(y_true, y_pred, zero_division=0))
        if total
        else None,
        "confusion_matrix_labels_0_1": [
            [int(tn), int(fp)],
            [int(fn), int(tp)],
        ],
        "false_positive_rate": float(fp / (fp + tn)) if (fp + tn) else None,
        "false_negative_rate": float(fn / (fn + tp)) if (fn + tp) else None,
    }


def grouped_metrics(frame, prediction_column, group_column):
    output = {}
    for group, rows in frame.groupby(group_column, dropna=False):
        key = "<MISSING>" if pd.isna(group) else str(group)
        output[key] = classification_metrics(
            rows["target"].astype(int), rows[prediction_column].astype(int)
        )
    return output


def main():
    if not (MODEL_DIR / "candidate.joblib").is_file():
        raise FileNotFoundError(
            f"Run ml/train_multilingual_candidate.py first: {MODEL_DIR / 'candidate.joblib'}"
        )

    all_data = load_scam_data()
    test = all_data[all_data["split"] == "test"].copy().reset_index(drop=True)
    if test.empty:
        raise ValueError("The existing dataset has no rows marked split='test'.")
    test["normalized_text"] = test["text"].map(normalize_text)
    y_true = test["target"].to_numpy(dtype=int)

    manifest = json.loads((MODEL_DIR / "manifest.json").read_text(encoding="utf-8"))
    training_summary = json.loads(
        (MODEL_DIR / "training_summary.json").read_text(encoding="utf-8")
    )
    candidate = joblib.load(MODEL_DIR / "candidate.joblib")
    threshold = float(manifest["scam_threshold"])
    selected_variant = manifest["selected_variant"]
    variant_names = ("word_tfidf", "char_tfidf", "word_char_tfidf")
    systems = {}
    score_by_system = {}
    candidate_probabilities = None

    for variant in variant_names:
        pipeline = (
            candidate
            if variant == selected_variant
            else joblib.load(MODEL_DIR / f"{variant}.joblib")
        )
        probabilities = pipeline.predict_proba(test["text"].astype(str))[:, 1]
        variant_threshold = float(
            training_summary["validation_metrics"][variant]["selected_threshold"][
                "threshold"
            ]
        )
        test[f"{variant}_probability"] = probabilities
        test[f"{variant}_default"] = (probabilities >= 0.5).astype(int)
        test[f"{variant}_tuned"] = (probabilities >= variant_threshold).astype(int)
        systems[f"{variant}_default"] = test[f"{variant}_default"].to_numpy(dtype=int)
        systems[f"{variant}_tuned"] = test[f"{variant}_tuned"].to_numpy(dtype=int)
        score_by_system[f"{variant}_default"] = probabilities
        score_by_system[f"{variant}_tuned"] = probabilities
        if variant == selected_variant:
            candidate_probabilities = probabilities
            systems["candidate_default"] = systems[f"{variant}_default"]
            systems["candidate_tuned"] = systems[f"{variant}_tuned"]
            score_by_system["candidate_default"] = probabilities
            score_by_system["candidate_tuned"] = probabilities

    test["candidate_probability"] = candidate_probabilities

    baselines = (
        (
            "current_experimental_multilingual",
            MODEL_DIR.parents[0]
            / "three_class_multilingual_experimental_model.joblib",
            MODEL_DIR.parents[0]
            / "three_class_multilingual_experimental_vectorizer.joblib",
        ),
        (
            "current_production_three_class",
            MODEL_DIR.parents[0] / "three_class_model.joblib",
            MODEL_DIR.parents[0] / "three_class_tfidf_vectorizer.joblib",
        ),
    )
    for name, model_path, vectorizer_path in baselines:
        model = joblib.load(model_path)
        vectorizer = joblib.load(vectorizer_path)
        predicted_classes = model.predict(
            vectorizer.transform(test["text"].astype(str))
        )
        predictions = (np.asarray(predicted_classes) == 2).astype(int)
        test[name] = predictions
        systems[name] = predictions

    indicators = [indicators_for(text) for text in test["text"].astype(str)]
    rule_any = np.asarray([bool(matches) for matches in indicators], dtype=int)
    rule_high = np.asarray([len(matches) >= 2 for matches in indicators], dtype=int)
    test["rule_indicators"] = ["; ".join(matches) for matches in indicators]
    test["rule_any_indicator"] = rule_any
    test["rule_two_or_more_indicators"] = rule_high
    systems["existing_rules_any_indicator"] = rule_any
    systems["existing_rules_two_or_more"] = rule_high

    predictor = PortablePredictor(BASE_DIR / "backend" / "models" / "sms_portable.json")
    hybrid_warning = []
    hybrid_high = []
    for text, matches in zip(test["text"].astype(str), indicators):
        result = predictor.predict(text)
        if len(matches) >= 2:
            risk_level = "HIGH"
        elif result["matched_features"] == 0:
            risk_level = "MEDIUM"
        elif result["label"] == "spam" and result["spam_score"] >= 0.75:
            risk_level = "HIGH"
        elif result["label"] == "spam" or matches:
            risk_level = "MEDIUM"
        elif result["spam_score"] > 0.25:
            risk_level = "MEDIUM"
        else:
            risk_level = "LOW"
        hybrid_warning.append(int(risk_level != "LOW"))
        hybrid_high.append(int(risk_level == "HIGH"))
    test["current_hybrid_warning"] = hybrid_warning
    test["current_hybrid_high"] = hybrid_high
    systems["current_hybrid_non_low_warning"] = np.asarray(hybrid_warning, dtype=int)
    systems["current_hybrid_high_risk"] = np.asarray(hybrid_high, dtype=int)

    metrics = {}
    for name, predictions in systems.items():
        test[name] = predictions
        metrics[name] = {
            "overall": classification_metrics(y_true, predictions),
            "by_language": grouped_metrics(test, name, "language"),
            "by_source": grouped_metrics(test, name, "source"),
        }

    test_split_groups = set(test["group_id"].astype(str))
    development_groups = set(
        all_data.loc[all_data["split"].isin(["train", "validation"]), "group_id"]
        .astype(str)
    )
    normalized_test = set(test["normalized_text"])
    development_texts = set(
        all_data.loc[
            all_data["split"].isin(["train", "validation"]), "text"
        ].map(normalize_text)
    )
    overlapping_groups = sorted(test_split_groups.intersection(development_groups))
    exact_text_overlap = len(normalized_test.intersection(development_texts))
    test_data_types = {
        str(key): int(value)
        for key, value in test["data_type"].fillna("<MISSING>").value_counts().items()
    }
    test_source_types = {
        str(key): int(value)
        for key, value in test["source"].value_counts().items()
    }
    report = {
        "version": "multilingual_v2",
        "test_set": {
            "records_evaluated": int(len(test)),
            "target_rows": "class_3=0 Legitimate vs class_3=2 Scam/Fraud",
            "general_spam_class_excluded": True,
            "synthetic_rows_in_test": int(test["is_synthetic"].sum()),
            "data_type_counts": test_data_types,
            "source_marked_synthetic_rows": int(test["is_synthetic"].sum()),
            "source_counts": test_source_types,
            "language_counts": {
                str(key): int(value)
                for key, value in test["language"].value_counts().items()
            },
            "existing_test_group_ids": int(len(test_split_groups)),
            "group_ids_also_in_development": overlapping_groups,
            "exact_normalized_texts_also_in_development": int(exact_text_overlap),
            "independent_untouched_real_message_test_available": False,
            "row_level_legacy_holdout_available": True,
            "source_independent_holdout_available": False,
            "limitation": (
                "The legacy test split is row-level held out but not an "
                "independent source/group holdout: all source-level group IDs "
                "also occur in development, and its data_type values are "
                "unspecified. Results below are diagnostic comparisons only, "
                "not verified real-world or source-independent performance."
            ),
        },
        "candidate": {
            "selected_variant": manifest["selected_variant"],
            "selected_threshold": threshold,
            "threshold_selected_on_grouped_validation_only": True,
            "feature_comparison": {
                variant: {
                    "validation": training_summary["validation_metrics"][variant],
                    "test_default_threshold": metrics[f"{variant}_default"]["overall"],
                    "test_validation_tuned_threshold": metrics[
                        f"{variant}_tuned"
                    ]["overall"],
                }
                for variant in variant_names
            },
        },
        "metrics": metrics,
        "interpretation": {
            "existing_rules_any_indicator": (
                "Rule-only positive means at least one configured English "
                "indicator matched."
            ),
            "existing_rules_two_or_more": (
                "Rule-only high-risk condition used by the current /analyze "
                "route; not a calibrated fraud classifier."
            ),
            "current_hybrid_non_low_warning": (
                "The existing portable SMS model plus current rules, "
                "reproducing /analyze risk-level logic; its model was trained "
                "on spam labels, not verified fraud labels."
            ),
            "current_hybrid_high_risk": (
                "Current /analyze HIGH output; warning-level comparison only."
            ),
            "candidate_feature_input": "text only",
        },
    }

    prediction_columns = [
        "original_id",
        "text",
        "target",
        "language",
        "source",
        "data_type",
        "scam_category",
        "group_id",
        "candidate_probability",
        "rule_indicators",
    ] + list(systems)
    REPORT_DIR.mkdir(parents=True, exist_ok=True)
    test[prediction_columns].to_csv(
        REPORT_DIR / "test_predictions.csv", index=False, encoding="utf-8"
    )
    errors = []
    for name, predictions in systems.items():
        incorrect = np.flatnonzero(predictions != y_true)
        for index in incorrect:
            row = test.iloc[index]
            errors.append(
                {
                    "model": name,
                    "original_id": row["original_id"],
                    "text": row["text"],
                    "true_label": int(y_true[index]),
                    "predicted_label": int(predictions[index]),
                    "candidate_probability": (
                        float(score_by_system[name][index])
                        if name in score_by_system
                        else None
                    ),
                    "language": row["language"],
                    "source": row["source"],
                    "data_type": row["data_type"],
                    "scam_category": row.get("scam_category", ""),
                    "group_id": row["group_id"],
                }
            )
    pd.DataFrame(errors).to_csv(
        REPORT_DIR / "misclassified_examples.csv",
        index=False,
        encoding="utf-8",
    )
    (REPORT_DIR / "evaluation.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    print(f"Diagnostic rows evaluated: {len(test)}")
    print(
        "Independent untouched real-message test available: "
        "NO (legacy test groups overlap and data_type is unspecified)"
    )
    for name, values in metrics.items():
        overall = values["overall"]
        print(
            f"{name}: accuracy={overall['accuracy']:.4f}, "
            f"precision={overall['scam_precision']:.4f}, "
            f"recall={overall['scam_recall']:.4f}, "
            f"F1={overall['scam_f1']:.4f}, "
            f"FPR={overall['false_positive_rate']:.4f}, "
            f"FNR={overall['false_negative_rate']:.4f}, "
            f"CM={overall['confusion_matrix_labels_0_1']}"
        )
    print(f"Evaluation report: {REPORT_DIR / 'evaluation.json'}")
    print(f"Misclassified examples: {REPORT_DIR / 'misclassified_examples.csv'}")
    print(f"Test predictions: {REPORT_DIR / 'test_predictions.csv'}")


if __name__ == "__main__":
    main()
