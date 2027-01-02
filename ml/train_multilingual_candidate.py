import json

import joblib
import numpy as np
import pandas as pd
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import confusion_matrix, precision_score, recall_score, f1_score
from sklearn.pipeline import FeatureUnion, Pipeline

from multilingual_candidate_utils import (
    MODEL_DIR,
    PREPARED_SEED_PATH,
    grouped_train_validation,
    load_scam_data,
)


VARIANTS = {
    "word_tfidf": "Word TF-IDF",
    "char_tfidf": "Character TF-IDF",
    "word_char_tfidf": "Combined word + character TF-IDF",
}
THRESHOLD_GRID = np.round(np.arange(0.05, 0.951, 0.01), 2)


def metrics_at_threshold(y_true, probabilities, threshold):
    predicted = (probabilities >= threshold).astype(int)
    tn, fp, fn, tp = confusion_matrix(y_true, predicted, labels=[0, 1]).ravel()
    return {
        "threshold": float(threshold),
        "accuracy": float((tn + tp) / max(tn + fp + fn + tp, 1)),
        "scam_precision": float(precision_score(y_true, predicted, zero_division=0)),
        "scam_recall": float(recall_score(y_true, predicted, zero_division=0)),
        "scam_f1": float(f1_score(y_true, predicted, zero_division=0)),
        "confusion_matrix": [[int(tn), int(fp)], [int(fn), int(tp)]],
    }


def choose_threshold(y_true, probabilities):
    results = [
        metrics_at_threshold(y_true, probabilities, threshold)
        for threshold in THRESHOLD_GRID
    ]
    return max(
        results,
        key=lambda result: (
            result["scam_f1"],
            result["scam_precision"],
            -abs(result["threshold"] - 0.5),
        ),
    )


def make_vectorizer(variant):
    word = TfidfVectorizer(
        analyzer="word",
        ngram_range=(1, 2),
        min_df=2,
        max_features=100_000,
        sublinear_tf=True,
    )
    char = TfidfVectorizer(
        analyzer="char",
        ngram_range=(2, 5),
        min_df=2,
        max_features=100_000,
        sublinear_tf=True,
    )
    if variant == "word_tfidf":
        features = word
    elif variant == "char_tfidf":
        features = char
    else:
        features = FeatureUnion([("word", word), ("char", char)])
    return Pipeline(
        [
            ("tfidf", features),
            (
                "classifier",
                LogisticRegression(
                    max_iter=1000,
                    class_weight="balanced",
                    random_state=42,
                ),
            ),
        ]
    )


def main():
    if not PREPARED_SEED_PATH.is_file():
        raise FileNotFoundError(
            f"Run ml/prepare_multilingual_seed.py first: {PREPARED_SEED_PATH}"
        )

    dataset = load_scam_data()
    train_base, validation = grouped_train_validation(dataset)
    seed = pd.read_csv(PREPARED_SEED_PATH, encoding="utf-8", dtype="string")
    required_seed = {"text", "label", "language", "source", "split_group", "data_type"}
    missing = required_seed.difference(seed.columns)
    if missing:
        raise ValueError(f"Prepared seed is missing columns: {sorted(missing)}")
    if not set(seed["label"].dropna()).issubset({"safe", "scam"}):
        raise ValueError("Prepared seed labels must be only 'safe' or 'scam'.")
    seed["target"] = seed["label"].map({"safe": 0, "scam": 1}).astype(int)
    seed["text"] = seed["text"].astype(str)
    seed["source"] = seed["source"].astype(str)
    seed["language"] = seed["language"].astype(str)
    seed["group_id"] = seed["split_group"].astype(str)
    train = pd.concat([train_base, seed], ignore_index=True, sort=False)
    if train["target"].nunique() != 2:
        raise ValueError("Training data must contain both legitimate and scam labels.")

    X_train = train["text"].astype(str)
    y_train = train["target"].astype(int)
    X_validation = validation["text"].astype(str)
    y_validation = validation["target"].astype(int)
    MODEL_DIR.mkdir(parents=True, exist_ok=True)

    summary = {
        "training_data": {
            "base_train_rows": int(len(train_base)),
            "synthetic_base_train_rows": int(train_base["is_synthetic"].sum()),
            "synthetic_seed_rows": int(len(seed)),
            "total_train_rows": int(len(train)),
            "validation_rows": int(len(validation)),
            "train_label_counts": {
                str(key): int(value)
                for key, value in y_train.value_counts().sort_index().items()
            },
            "validation_label_counts": {
                str(key): int(value)
                for key, value in y_validation.value_counts().sort_index().items()
            },
            "train_group_count": int(
                train_base["group_component"].nunique()
                + seed["group_id"].nunique()
            ),
            "validation_group_count": int(validation["group_component"].nunique()),
            "validation_source_counts": {
                str(key): int(value)
                for key, value in validation["source"].value_counts().items()
            },
            "validation_synthetic_rows": int(validation["is_synthetic"].sum()),
            "validation_rows_exclude_synthetic": True,
            "synthetic_seed_used_for_training_only": True,
            "general_spam_class_excluded_not_mapped_to_scam": True,
            "text_only_model_input": True,
        },
        "validation_metrics": {},
    }

    fitted_models = {}
    for variant, title in VARIANTS.items():
        print(f"\nTraining {title}...")
        pipeline = make_vectorizer(variant)
        pipeline.fit(X_train, y_train)
        probabilities = pipeline.predict_proba(X_validation)[:, 1]
        selected = choose_threshold(y_validation.to_numpy(), probabilities)
        default_metrics = metrics_at_threshold(y_validation, probabilities, 0.5)
        summary["validation_metrics"][variant] = {
            "title": title,
            "default_threshold": default_metrics,
            "selected_threshold": selected,
        }
        fitted_models[variant] = pipeline
        output_path = MODEL_DIR / f"{variant}.joblib"
        joblib.dump(pipeline, output_path)
        print(
            f"Validation scam F1={selected['scam_f1']:.4f}, "
            f"precision={selected['scam_precision']:.4f}, "
            f"recall={selected['scam_recall']:.4f}, "
            f"threshold={selected['threshold']:.2f}"
        )
        print(f"Saved: {output_path.relative_to(MODEL_DIR.parents[1])}")

    selected_variant = max(
        VARIANTS,
        key=lambda name: (
            summary["validation_metrics"][name]["selected_threshold"]["scam_f1"],
            summary["validation_metrics"][name]["selected_threshold"]["scam_precision"],
            -abs(
                summary["validation_metrics"][name]["selected_threshold"]["threshold"]
                - 0.5
            ),
        ),
    )
    candidate_path = MODEL_DIR / "candidate.joblib"
    joblib.dump(fitted_models[selected_variant], candidate_path)
    selected_threshold = summary["validation_metrics"][selected_variant][
        "selected_threshold"
    ]["threshold"]
    manifest = {
        "version": "multilingual_v2",
        "selected_variant": selected_variant,
        "selected_title": VARIANTS[selected_variant],
        "scam_threshold": selected_threshold,
        "classes": {"0": "Legitimate", "1": "Scam / Fraud"},
        "preprocessing": "TF-IDF fitted only on grouped training partition",
        "input": "text only",
        "metadata_excluded_from_features": [
            "label",
            "language",
            "category",
            "source",
            "scenario_id",
            "split_group",
        ],
        "threshold_tuned_on": "source/scenario-grouped validation split",
        "test_used_for_model_selection": False,
        "general_spam_mapped_to_scam": False,
    }
    summary["selected_candidate"] = manifest
    (MODEL_DIR / "training_summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    (MODEL_DIR / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    loaded = joblib.load(candidate_path)
    smoke_texts = [
        "आज आपका खाता बंद हो जाएगा। इस नंबर पर OTP भेजें।",
        "आपका खाता चालू है। किसी को OTP न बताएं।",
    ]
    smoke_probabilities = loaded.predict_proba(smoke_texts)[:, 1]
    smoke_predictions = (smoke_probabilities >= selected_threshold).astype(int)
    print(f"\nSelected candidate: {selected_variant}")
    print(f"Candidate artifact: {candidate_path}")
    print(
        "Reloaded candidate smoke predictions:",
        [
            {
                "class": int(prediction),
                "scam_score": round(float(probability), 4),
            }
            for prediction, probability in zip(
                smoke_predictions, smoke_probabilities
            )
        ],
    )
    print(f"Manifest: {MODEL_DIR / 'manifest.json'}")


if __name__ == "__main__":
    main()
