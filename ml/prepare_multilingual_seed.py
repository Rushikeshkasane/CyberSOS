import hashlib
import importlib
import json
from pathlib import Path

import pandas as pd

from multilingual_candidate_utils import (
    BASE_DIR,
    normalize_language,
    normalize_text,
)


INPUT_PATH = (
    BASE_DIR / "datasets" / "raw" / "cybersos_multilingual_seed.csv"
)
OUTPUT_DIR = BASE_DIR / "datasets" / "processed" / "multilingual_v2"
PREPARED_PATH = OUTPUT_DIR / "prepared_seed.csv"
REVIEW_PATH = OUTPUT_DIR / "label_review.csv"
AUDIT_PATH = OUTPUT_DIR / "preparation_audit.json"
TEXT_COLUMNS = {
    "text",
    "message",
    "cleaned_message",
    "original_english",
    "sms",
    "body",
    "content",
    "text_message",
}
REQUIRED_COLUMNS = ["text", "label", "language", "category", "source"]


def value_counts(frame, column):
    if column not in frame.columns:
        return {}
    values = frame[column].astype("string").fillna("<MISSING>")
    return {str(key): int(count) for key, count in values.value_counts().items()}


def existing_dataset_frames():
    root = BASE_DIR / "datasets"
    seed_resolved = INPUT_PATH.resolve()
    frames = []
    for path in sorted(root.rglob("*")):
        if not path.is_file() or path.resolve() == seed_resolved:
            continue
        if "multilingual_v2" in path.parts:
            continue
        if path.suffix.casefold() == ".csv":
            frames.append((path, pd.read_csv(path, encoding="utf-8-sig")))
        elif path.suffix.casefold() == ".xlsx":
            for sheet, frame in pd.read_excel(path, sheet_name=None).items():
                frames.append((Path(f"{path}::{sheet}"), frame))
        elif path.name == "SMSSpamCollection":
            frame = pd.read_csv(
                path,
                sep="\t",
                header=None,
                names=["label", "message"],
                encoding="utf-8",
            )
            frames.append((path, frame))
        elif path.suffix.casefold() == ".arrow":
            pa = importlib.import_module("pyarrow")
            ipc = importlib.import_module("pyarrow.ipc")

            with path.open("rb") as arrow_file:
                try:
                    table = ipc.open_file(arrow_file).read_all()
                except pa.ArrowInvalid:
                    arrow_file.seek(0)
                    table = ipc.open_stream(arrow_file).read_all()
            frames.append((path, table.to_pandas()))
    return frames


def overlap_audit(seed_texts):
    overlaps = []
    scanned = []
    for path, frame in existing_dataset_frames():
        text_columns = [
            str(column)
            for column in frame.columns
            if str(column).casefold() in TEXT_COLUMNS
        ]
        dataset_name = (
            str(path.relative_to(BASE_DIR))
            if path.is_relative_to(BASE_DIR)
            else str(path)
        )
        scanned.append(
            {
                "dataset": dataset_name,
                "rows": int(len(frame)),
                "text_columns_checked": text_columns,
            }
        )
        for column in text_columns:
            keys = frame[column].dropna().map(normalize_text)
            matching = keys[keys.isin(seed_texts)]
            if not matching.empty:
                overlaps.append(
                    {
                        "dataset": dataset_name,
                        "column": str(column),
                        "matching_rows": int(len(matching)),
                        "matching_unique_texts": int(matching.nunique()),
                    }
                )
    return overlaps, scanned


def main():
    if not INPUT_PATH.is_file():
        raise FileNotFoundError(f"Uploaded seed dataset not found: {INPUT_PATH}")

    original = pd.read_csv(INPUT_PATH, encoding="utf-8", dtype="string")
    missing_columns = sorted(set(REQUIRED_COLUMNS).difference(original.columns))
    if missing_columns:
        raise ValueError(f"Seed CSV is missing required columns: {missing_columns}")

    print(f"Seed input: {INPUT_PATH.relative_to(BASE_DIR)}")
    print(f"Rows before cleaning: {len(original)}")
    before_counts = {
        name: value_counts(original, name)
        for name in ("label", "language", "source")
    }
    for name, counts in before_counts.items():
        print(f"Before cleaning by {name}: {counts}")

    frame = original.copy()
    reasons = [[] for _ in range(len(frame))]

    required_rows = REQUIRED_COLUMNS.copy()
    if "scenario_id" in frame.columns:
        required_rows.append("scenario_id")
    for column in required_rows:
        missing = frame[column].isna() | frame[column].str.strip().eq("")
        for index in frame.index[missing]:
            reasons[index].append(f"missing_{column}")

    frame["_text_key"] = frame["text"].fillna("").map(normalize_text)
    frame["_label_key"] = frame["label"].fillna("").str.strip().str.casefold()
    label_values = {"scam": "scam", "safe": "safe"}

    conflicting_keys = set()
    valid_text_rows = frame[frame["_text_key"].ne("")]
    label_counts = valid_text_rows.groupby("_text_key")["_label_key"].nunique()
    conflicting_keys.update(label_counts[label_counts > 1].index)
    for index in frame.index[frame["_text_key"].isin(conflicting_keys)]:
        reasons[index].append("conflicting_labels_for_normalized_text")

    for index, row in frame.iterrows():
        label = row["_label_key"]
        if label and label not in label_values:
            reasons[index].append(f"ambiguous_label:{label}")
        if row["_text_key"] == "":
            reasons[index].append("empty_text")

    review_mask = [bool(reason) for reason in reasons]
    review = original.loc[review_mask].copy()
    review["review_reason"] = [
        ";".join(reasons[index]) for index, flagged in enumerate(review_mask) if flagged
    ]

    accepted = frame.loc[[not flagged for flagged in review_mask]].copy()
    accepted["_normalized_language"] = accepted["language"].map(normalize_language)
    accepted["_normalized_label"] = accepted["_label_key"].map(label_values)
    accepted_before_deduplication = len(accepted)
    accepted = accepted.drop_duplicates(subset=["_text_key"], keep="first")

    if "scenario_id" in accepted.columns:
        groups = accepted["scenario_id"].astype(str).str.strip()
        missing_group = groups.eq("")
        groups.loc[missing_group] = accepted.loc[missing_group, "_text_key"].map(
            lambda text: hashlib.sha256(text.encode("utf-8")).hexdigest()
        )
        accepted["split_group"] = "seed_scenario:" + groups
    else:
        accepted["split_group"] = accepted["_text_key"].map(
            lambda text: "seed_text:"
            + hashlib.sha256(text.encode("utf-8")).hexdigest()
        )
    accepted["data_type"] = accepted["source"].str.strip().str.casefold().map(
        lambda source: "synthetic" if source == "synthetic" else "source_labelled"
    )

    prepared_columns = [
        "text",
        "_normalized_label",
        "_normalized_language",
        "category",
        "source",
        "split_group",
        "data_type",
    ]
    if "scenario_id" in accepted.columns:
        prepared_columns.append("scenario_id")
    prepared = accepted[prepared_columns].rename(
        columns={
            "_normalized_label": "label",
            "_normalized_language": "language",
        }
    )

    output_overlaps, scanned_datasets = overlap_audit(
        set(frame.loc[frame["_text_key"].ne(""), "_text_key"])
    )
    after_counts = {
        "label": value_counts(prepared, "label"),
        "language": value_counts(prepared, "language"),
        "source": value_counts(prepared, "source"),
    }
    audit = {
        "input_path": str(INPUT_PATH.relative_to(BASE_DIR)),
        "input_encoding": "UTF-8",
        "rows_before_cleaning": int(len(original)),
        "rows_after_cleaning": int(len(prepared)),
        "rows_sent_for_review": int(len(review)),
        "missing_values_by_column": {
            str(column): int(count)
            for column, count in original.isna().sum().items()
        },
        "missing_or_empty_required_values_by_column": {
            column: int(
                (
                    original[column].isna()
                    | original[column].fillna("").str.strip().eq("")
                ).sum()
            )
            for column in required_rows
        },
        "duplicate_normalized_text_rows": int(
            frame["_text_key"].duplicated(keep=False).sum()
        ),
        "duplicate_rows_removed": int(
            accepted_before_deduplication - len(prepared)
        ),
        "conflicting_normalized_texts": int(len(conflicting_keys)),
        "ambiguous_label_rows": int(
            sum(any(reason.startswith("ambiguous_label:") for reason in row) for row in reasons)
        ),
        "before_counts": before_counts,
        "after_counts": after_counts,
        "existing_datasets_scanned": scanned_datasets,
        "exact_text_overlaps_with_existing_datasets": output_overlaps,
        "input_scenario_id_present": "scenario_id" in original.columns,
        "scenario_group_count": int(prepared["split_group"].nunique()),
        "feature_columns": ["text"],
        "raw_file_modified": False,
    }

    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    prepared.to_csv(PREPARED_PATH, index=False, encoding="utf-8")
    review.to_csv(REVIEW_PATH, index=False, encoding="utf-8")
    AUDIT_PATH.write_text(
        json.dumps(audit, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    print(f"Rows after cleaning: {len(prepared)}")
    for name, counts in after_counts.items():
        print(f"After cleaning by {name}: {counts}")
    print(f"Rows flagged for review: {len(review)}")
    print(f"Exact overlaps in existing datasets: {output_overlaps}")
    print(f"Prepared seed: {PREPARED_PATH.relative_to(BASE_DIR)}")
    print(f"Label review: {REVIEW_PATH.relative_to(BASE_DIR)}")
    print(f"Audit report: {AUDIT_PATH.relative_to(BASE_DIR)}")


if __name__ == "__main__":
    main()
