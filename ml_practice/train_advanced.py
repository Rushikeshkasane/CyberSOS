"""Tune text classifiers on training data and evaluate once on a fresh holdout."""

from __future__ import annotations

import argparse
import json
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any

import joblib
import pandas as pd
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression, SGDClassifier
from sklearn.metrics import (
    accuracy_score,
    classification_report,
    confusion_matrix,
    f1_score,
    make_scorer,
    precision_score,
    recall_score,
)
from sklearn.model_selection import RandomizedSearchCV, StratifiedGroupKFold
from sklearn.naive_bayes import ComplementNB, MultinomialNB
from sklearn.pipeline import FeatureUnion, Pipeline
from sklearn.svm import LinearSVC

from ml_practice.generate_advanced_datasets import NearDuplicateIndex, _norm


ROOT = Path(__file__).resolve().parents[1]
TRAIN_PATH = ROOT / "datasets" / "raw" / "marathi_sms_1000.csv"
TRAIN_METADATA_PATH = (
    ROOT / "datasets" / "raw" / "marathi_sms_1000_metadata.json"
)
HOLDOUT_PATH = ROOT / "datasets" / "evaluation" / "marathi_sms_holdout.csv"
HOLDOUT_METADATA_PATH = (
    ROOT / "datasets" / "evaluation" / "marathi_sms_holdout_metadata.json"
)
MODEL_DIR = Path(__file__).resolve().parent / "saved_models"
BASELINE_VECTORIZER_PATH = MODEL_DIR / "tfidf_vectorizer.joblib"
BASELINE_NB_PATH = MODEL_DIR / "multinomial_nb_model.joblib"
PREVIOUS_PIPELINE_PATH = MODEL_DIR / "improved_sms_pipeline.joblib"
LABELS = ["ham", "spam"]
RANDOM_STATE = 42
N_SPLITS = 5
N_ITER = 24
NEAR_DUPLICATE_LIMIT = 0.86

MANUAL_MESSAGES = [
    ("ham", "आज दुपारी बाजारातून ताज्या भाज्या घेऊन येतो."),
    ("ham", "तुझी पाण्याची बाटली वर्गात राहिली आहे."),
    ("ham", "आईला स्टेशनवर सोडून मग कार्यालयात जाईन."),
    ("ham", "रविवारी घरची साफसफाई करूया, वेळ ठरव."),
    ("ham", "मी पुस्तक वाचून झाल्यावर तुला परत देईन."),
    ("ham", "आज हवामान छान आहे, संध्याकाळी फिरायला जाऊ."),
    ("ham", "Aaj jevan thoda ushira hoil, tu aadhi khaun ghe."),
    ("ham", "Udya sakali bus stop var bhetu, mi veles nighen."),
    ("ham", "ताईने बनवलेला डबा फ्रिजच्या वरच्या कप्प्यात ठेवला."),
    ("ham", "काम संपल्यावर आपण जुन्या मित्रांना भेटायला जाऊ."),
    ("spam", "तुमचा parcel परत जाणार, address उघडण्यासाठी <URL> वर OTP <OTP> द्या."),
    ("spam", "मोफत बक्षीस मिळाले; courier सोडवण्यासाठी आधी delivery fee भरा."),
    ("spam", "KYC थांबले आहे, खाते बंद होण्याआधी PIN <OTP> पाठवा."),
    ("spam", "नोकरी पक्की करण्यासाठी आजच refundable joining पैसे पाठवा."),
    ("spam", "वीज जोडणी चालू ठेवण्यासाठी अनोळखी payment link वर card तपशील भरा."),
    ("spam", "Loan मंजूर म्हणत आहेत; file release साठी आधी processing charge भरा."),
    ("spam", "तुमच्या खात्यात refund तयार आहे, password आणि OTP <OTP> reply करा."),
    ("spam", "SIM बंद होणार असल्याचा दावा करून caller तुमचा secret code मागतोय."),
    ("spam", "Tumhala lottery lagli aahe, claim karayla aadhi fee pathva <URL>."),
    ("spam", "Bank account unlock karayla agent la OTP <OTP> sangayla sangtat."),
]


def _read_dataset(path: Path) -> pd.DataFrame:
    if not path.is_file():
        raise FileNotFoundError(f"Dataset not found: {path}")
    frame = pd.read_csv(path, encoding="utf-8-sig", dtype="string")
    if list(frame.columns) != ["text", "label"]:
        raise ValueError(f"{path.name} must have exactly text,label columns.")
    if frame.isna().any().any():
        raise ValueError(f"{path.name} contains missing text or label values.")
    frame["text"] = frame["text"].str.strip()
    frame["label"] = frame["label"].str.strip().str.casefold()
    if (frame["text"] == "").any():
        raise ValueError(f"{path.name} contains empty messages.")
    if not set(frame["label"].unique()).issubset(set(LABELS)):
        raise ValueError(f"{path.name} contains labels outside {LABELS}.")
    if frame["label"].nunique() != 2:
        raise ValueError(f"{path.name} must contain both ham and spam.")
    return frame.reset_index(drop=True)


def _metadata_groups(path: Path, expected_rows: int) -> list[str]:
    metadata = json.loads(path.read_text(encoding="utf-8"))
    groups = metadata.get("row_group_keys")
    if not isinstance(groups, list) or len(groups) != expected_rows:
        raise ValueError(
            f"{path.name} must contain one row_group_keys entry per CSV row."
        )
    return [str(group) for group in groups]


def _audit_texts(
    train_texts: list[str], holdout_texts: list[str]
) -> dict[str, int]:
    def count_duplicates(texts: list[str]) -> int:
        index = NearDuplicateIndex([])
        duplicates = 0
        for text in texts:
            if index.contains(text):
                duplicates += 1
            index.add(text)
        return duplicates

    train_exact = len(train_texts) - len({_norm(text) for text in train_texts})
    holdout_exact = len(holdout_texts) - len({_norm(text) for text in holdout_texts})
    train_near = count_duplicates(train_texts)
    holdout_near = count_duplicates(holdout_texts)
    train_index = NearDuplicateIndex(train_texts)
    cross_near = sum(train_index.contains(text) for text in holdout_texts)
    return {
        "train_exact_duplicate_rows": train_exact,
        "holdout_exact_duplicate_rows": holdout_exact,
        "train_near_duplicate_rows": train_near,
        "holdout_near_duplicate_rows": holdout_near,
        "near_duplicate_train_holdout_overlap": int(cross_near),
    }


def _feature_union() -> FeatureUnion:
    return FeatureUnion(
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


def _model_searches() -> list[tuple[str, Pipeline, dict[str, list[Any]]]]:
    common = {
        "features__word__ngram_range": [(1, 1), (1, 2)],
        "features__word__min_df": [1, 2, 3],
        "features__word__sublinear_tf": [True, False],
        "features__char__ngram_range": [(2, 5), (3, 6)],
        "features__char__min_df": [1, 2, 3],
        "features__char__sublinear_tf": [True, False],
    }

    def pipeline(classifier: Any) -> Pipeline:
        return Pipeline(
            [("features", _feature_union()), ("classifier", classifier)]
        )

    def params(**classifier_params: list[Any]) -> dict[str, list[Any]]:
        return {**common, **classifier_params}

    return [
        (
            "LogisticRegression",
            pipeline(
                LogisticRegression(
                    alpha=1.0, max_iter=3000, random_state=RANDOM_STATE
                )
            ),
            params(
                **{
                    "classifier__alpha": [
                        10.0,
                        2.0,
                        1.0,
                        0.5,
                        0.2,
                        0.1,
                    ],
                    "classifier__class_weight": [None, "balanced"],
                }
            ),
        ),
        (
            "LinearSVC",
            pipeline(LinearSVC(random_state=RANDOM_STATE)),
            params(
                **{
                    "classifier__C": [0.1, 0.5, 1.0, 2.0, 5.0, 10.0],
                    "classifier__class_weight": [None, "balanced"],
                }
            ),
        ),
        (
            "MultinomialNB",
            pipeline(MultinomialNB()),
            params(**{"classifier__alpha": [0.05, 0.1, 0.5, 1.0, 2.0, 5.0]}),
        ),
        (
            "ComplementNB",
            pipeline(ComplementNB()),
            params(**{"classifier__alpha": [0.05, 0.1, 0.5, 1.0, 2.0, 5.0]}),
        ),
        (
            "SGDClassifier",
            pipeline(
                SGDClassifier(
                    max_iter=3000, tol=1e-3, random_state=RANDOM_STATE
                )
            ),
            params(
                **{
                    "classifier__alpha": [1e-5, 1e-4, 1e-3, 1e-2],
                    "classifier__loss": ["hinge", "log_loss"],
                    "classifier__class_weight": [None, "balanced"],
                }
            ),
        ),
    ]


def _metrics(y_true: list[str], predictions: list[str]) -> dict[str, Any]:
    matrix = confusion_matrix(y_true, predictions, labels=LABELS).tolist()
    return {
        "sample_count": len(y_true),
        "accuracy": float(accuracy_score(y_true, predictions)),
        "spam_precision": float(
            precision_score(y_true, predictions, pos_label="spam", zero_division=0)
        ),
        "spam_recall": float(
            recall_score(y_true, predictions, pos_label="spam", zero_division=0)
        ),
        "spam_f1": float(
            f1_score(y_true, predictions, pos_label="spam", zero_division=0)
        ),
        "confusion_matrix_ham_spam": matrix,
    }


def _print_metrics(name: str, metrics: dict[str, Any]) -> None:
    print(
        f"{name}: accuracy={metrics['accuracy']:.2%}, "
        f"spam_precision={metrics['spam_precision']:.2%}, "
        f"spam_recall={metrics['spam_recall']:.2%}, "
        f"spam_f1={metrics['spam_f1']:.2%}, "
        f"confusion_matrix={metrics['confusion_matrix_ham_spam']}"
    )


def _display_parameters(
    algorithm: str, parameters: dict[str, Any]
) -> dict[str, Any]:
    displayed = dict(parameters)
    if algorithm == "LogisticRegression" and "classifier__alpha" in displayed:
        displayed["classifier__C"] = round(
            1.0 / float(displayed.pop("classifier__alpha")), 6
        )
    return displayed


def _check_manual_examples(
    train_texts: list[str], holdout_texts: list[str]
) -> None:
    if len(MANUAL_MESSAGES) < 20:
        raise ValueError("At least 20 manual examples are required.")
    used = train_texts + holdout_texts
    index = NearDuplicateIndex(used)
    if any(index.contains(text) for _, text in MANUAL_MESSAGES):
        raise ValueError(
            "A manual example overlaps with training or holdout data; "
            "replace it before running the manual sanity check."
        )


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Tune advanced Marathi spam/ham models and evaluate a held-out set."
    )
    parser.add_argument(
        "--output-model",
        type=Path,
        default=Path("ml_practice/saved_models/sms_advanced_pipeline_v2.joblib"),
        help="New model artifact path; existing model files are never overwritten.",
    )
    args = parser.parse_args()
    output_path = args.output_model
    if not output_path.is_absolute():
        output_path = ROOT / output_path
    output_path = output_path.resolve()
    manifest_path = output_path.with_name(
        f"{output_path.stem}_manifest.json"
    )
    if output_path.exists():
        raise FileExistsError(
            f"Refusing to overwrite an existing model: {output_path}"
        )
    if manifest_path.exists():
        raise FileExistsError(
            f"Refusing to overwrite an existing manifest: {manifest_path}"
        )

    train_frame = _read_dataset(TRAIN_PATH)
    holdout_frame = _read_dataset(HOLDOUT_PATH)
    train_metadata = json.loads(TRAIN_METADATA_PATH.read_text(encoding="utf-8"))
    holdout_metadata = json.loads(HOLDOUT_METADATA_PATH.read_text(encoding="utf-8"))
    if train_metadata.get("row_count") != len(train_frame):
        raise ValueError("Training metadata row count does not match the CSV.")
    if holdout_metadata.get("row_count") != len(holdout_frame):
        raise ValueError("Holdout metadata row count does not match the CSV.")
    if (
        holdout_metadata.get("distinct_generated_template_compositions")
        != len(holdout_frame)
    ):
        raise ValueError(
            "The holdout must have a distinct generated template composition per row."
        )
    train_groups = _metadata_groups(TRAIN_METADATA_PATH, len(train_frame))
    holdout_groups = _metadata_groups(HOLDOUT_METADATA_PATH, len(holdout_frame))
    train_texts = train_frame["text"].tolist()
    holdout_texts = holdout_frame["text"].tolist()
    audit = _audit_texts(train_texts, holdout_texts)
    print("Dataset leakage/quality audit:")
    print(
        f"  Training rows: {len(train_frame)}; "
        f"labels: {dict(Counter(train_frame['label']))}"
    )
    print(
        f"  Holdout rows: {len(holdout_frame)}; "
        f"labels: {dict(Counter(holdout_frame['label']))}"
    )
    print("  Missing values: training=0, holdout=0 (required to continue)")
    print(f"  Duplicate/near-duplicate findings: {audit}")
    if any(audit.values()):
        raise ValueError(
            "Duplicate or near-duplicate leakage found; refusing to tune or evaluate."
        )
    if set(train_groups) & set(holdout_groups):
        raise ValueError("Template/group identifiers overlap across train and holdout.")
    train_group_label_counts: dict[str, set[str]] = defaultdict(set)
    for group, label in zip(train_groups, train_frame["label"].tolist()):
        train_group_label_counts[group].add(label)
    if any(len(labels) > 1 for labels in train_group_label_counts.values()):
        raise ValueError("At least one training group has conflicting labels.")
    _check_manual_examples(train_texts, holdout_texts)

    print(
        "\nTraining-only model selection: RandomizedSearchCV with "
        f"{N_SPLITS}-fold StratifiedGroupKFold; {N_ITER} samples per algorithm."
    )
    print("Primary selection metric: spam F1. The independent holdout is not tuned on.")
    cv = StratifiedGroupKFold(
        n_splits=N_SPLITS, shuffle=True, random_state=RANDOM_STATE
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
    search_results: list[dict[str, Any]] = []
    best_search: RandomizedSearchCV | None = None
    best_name = ""
    best_quality = (-1.0, -1.0, -1.0, -1.0)
    for name, estimator, distributions in _model_searches():
        print(f"  Tuning {name}...")
        search = RandomizedSearchCV(
            estimator=estimator,
            param_distributions=distributions,
            n_iter=N_ITER,
            scoring=scoring,
            refit="spam_f1",
            cv=cv,
            random_state=RANDOM_STATE,
            n_jobs=1,
            error_score="raise",
            return_train_score=False,
        )
        search.fit(
            train_texts,
            train_frame["label"].tolist(),
            groups=train_groups,
        )
        index = int(search.best_index_)
        cv_result = {
            "algorithm": name,
            "best_parameters": _display_parameters(name, search.best_params_),
            "cv_spam_f1": float(search.cv_results_["mean_test_spam_f1"][index]),
            "cv_spam_precision": float(
                search.cv_results_["mean_test_spam_precision"][index]
            ),
            "cv_spam_recall": float(
                search.cv_results_["mean_test_spam_recall"][index]
            ),
            "cv_accuracy": float(
                search.cv_results_["mean_test_accuracy"][index]
            ),
            "iterations": N_ITER,
        }
        search_results.append(cv_result)
        print(
            f"    CV accuracy={cv_result['cv_accuracy']:.2%}, "
            f"precision={cv_result['cv_spam_precision']:.2%}, "
            f"recall={cv_result['cv_spam_recall']:.2%}, "
            f"spam F1={cv_result['cv_spam_f1']:.2%}"
        )
        quality = (
            cv_result["cv_spam_f1"],
            cv_result["cv_spam_recall"],
            cv_result["cv_spam_precision"],
            cv_result["cv_accuracy"],
        )
        if quality > best_quality:
            best_quality = quality
            best_search = search
            best_name = name

    if best_search is None:
        raise RuntimeError("No candidate model completed cross-validation.")

    # Holdout labels are not used in model selection.
    final_pipeline = best_search.best_estimator_
    holdout_labels = holdout_frame["label"].tolist()
    final_predictions = final_pipeline.predict(holdout_texts).tolist()
    final_metrics = _metrics(holdout_labels, final_predictions)

    baseline_vectorizer = joblib.load(BASELINE_VECTORIZER_PATH)
    baseline_model = joblib.load(BASELINE_NB_PATH)
    baseline_predictions = baseline_model.predict(
        baseline_vectorizer.transform(holdout_texts)
    ).tolist()
    baseline_metrics = _metrics(holdout_labels, baseline_predictions)

    previous_pipeline = joblib.load(PREVIOUS_PIPELINE_PATH)
    previous_predictions = previous_pipeline.predict(holdout_texts).tolist()
    previous_metrics = _metrics(holdout_labels, previous_predictions)

    output_path.parent.mkdir(parents=True, exist_ok=True)
    joblib.dump(final_pipeline, output_path)

    print("\nSelected model:")
    print(f"  Best algorithm: {best_name}")
    print(
        "  Best hyperparameters: "
        f"{_display_parameters(best_name, best_search.best_params_)}"
    )
    best_cv = next(row for row in search_results if row["algorithm"] == best_name)
    print(f"  Cross-validation accuracy: {best_cv['cv_accuracy']:.2%}")
    print(f"  Cross-validation spam F1: {best_cv['cv_spam_f1']:.2%}")
    print(
        "\nDiagnostic evaluation on the 200-message holdout "
        "(previously used to evaluate the earlier advanced model; "
        "never used for tuning):"
    )
    _print_metrics("  Original baseline", baseline_metrics)
    _print_metrics("  Previous improved model", previous_metrics)
    _print_metrics("  New advanced model", final_metrics)
    print("\nClassification report (new model):")
    print(
        classification_report(
            holdout_labels,
            final_predictions,
            labels=LABELS,
            target_names=LABELS,
            zero_division=0,
        )
    )
    print("Confusion matrix (rows=actual ham/spam, columns=predicted ham/spam):")
    print(confusion_matrix(holdout_labels, final_predictions, labels=LABELS))

    false_positives = [
        (text, truth, prediction)
        for text, truth, prediction in zip(
            holdout_texts, holdout_labels, final_predictions
        )
        if truth == "ham" and prediction == "spam"
    ]
    false_negatives = [
        (text, truth, prediction)
        for text, truth, prediction in zip(
            holdout_texts, holdout_labels, final_predictions
        )
        if truth == "spam" and prediction == "ham"
    ]
    print("\nFalse-positive examples (actual ham predicted spam):")
    for text, _, _ in false_positives[:10]:
        print(f"  {text}")
    if not false_positives:
        print("  None.")
    print("\nFalse-negative examples (actual spam predicted ham):")
    for text, _, _ in false_negatives[:10]:
        print(f"  {text}")
    if not false_negatives:
        print("  None.")

    print("\n20 separately written manual messages (not training/tuning/holdout):")
    manual_predictions = final_pipeline.predict(
        [text for _, text in MANUAL_MESSAGES]
    ).tolist()
    manual_errors = 0
    for (expected, text), predicted in zip(MANUAL_MESSAGES, manual_predictions):
        if expected != predicted:
            manual_errors += 1
        print(f"  expected={expected}; predicted={predicted}; text={text}")
    print(f"Manual example mismatches: {manual_errors}/{len(MANUAL_MESSAGES)}")

    manifest = {
        "model_name": "CyberSOS Marathi advanced spam/ham experimental",
        "label_meanings": {"ham": "dataset-labeled ham", "spam": "dataset-labeled spam"},
        "best_algorithm": best_name,
        "best_parameters": _display_parameters(
            best_name, best_search.best_params_
        ),
        "features": {
            "type": "FeatureUnion",
            "word_tfidf": "word unigrams and bigrams",
            "character_tfidf": "character n-grams, tuned range",
            "model_input": "message text only",
        },
        "training_dataset": str(TRAIN_PATH.relative_to(ROOT)),
        "training_metadata": str(TRAIN_METADATA_PATH.relative_to(ROOT)),
        "training_rows": len(train_frame),
        "training_class_counts": dict(Counter(train_frame["label"])),
        "model_artifact": str(output_path),
        "holdout_dataset": str(HOLDOUT_PATH.relative_to(ROOT)),
        "holdout_metadata": str(HOLDOUT_METADATA_PATH.relative_to(ROOT)),
        "holdout_rows": len(holdout_frame),
        "holdout_used_for_model_selection": False,
        "holdout_previously_used_for_diagnostic_evaluation": True,
        "cv": {
            "method": "StratifiedGroupKFold",
            "folds": N_SPLITS,
            "search": "RandomizedSearchCV",
            "iterations_per_algorithm": N_ITER,
            "primary_metric": "spam F1",
            "results": search_results,
        },
        "duplicate_audit": audit,
        "holdout_is_synthetic": True,
        "real_world_independent_evaluation_available": False,
        "limitations": [
            "Most training examples and all holdout examples are synthetic or template-generated.",
            "A synthetic holdout does not establish real-world fraud or spam performance.",
            "The holdout has previously been used to evaluate an earlier model, so this is diagnostic reuse rather than fresh final evidence.",
            "The original 24-row test metrics are from a different test set and are not directly comparable.",
            "The spam label is not a verified fraud label.",
        ],
        "final_holdout_metrics": final_metrics,
    }
    manifest_path.write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(f"\nSaved advanced pipeline: {output_path}")
    print(f"Saved model manifest: {manifest_path}")
    print(
        "\nReminder: the 200-message holdout was generated synthetically with "
        "separate template compositions. This is not a real-world independent test."
    )


if __name__ == "__main__":
    main()
