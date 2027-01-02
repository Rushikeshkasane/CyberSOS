"""Audit and prepare the Marathi SMS dataset using template-safe splits."""

from __future__ import annotations

import csv
import difflib
import json
import unicodedata
from collections import Counter, defaultdict
from datetime import date
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
SOURCE_PATH = ROOT / "datasets" / "raw" / "marathi_sms_spam.csv"
OUTPUT_DIR = ROOT / "datasets" / "processed" / "marathi_v3"
REPORT_DIR = ROOT / "reports" / "marathi_v3"
REQUIRED_COLUMNS = {
    "id",
    "text",
    "label",
    "category",
    "script",
    "template_id",
    "split",
}
TEXT_COLUMNS = {
    "text",
    "message",
    "sms",
    "content",
    "cleaned_message",
    "text_mr",
    "original_english",
}


def _read_csv(path: Path) -> tuple[list[str], list[dict[str, str]], str]:
    raw = path.read_bytes()
    encoding = "utf-8-sig"
    try:
        decoded = raw.decode(encoding)
    except UnicodeDecodeError:
        encoding = "utf-8"
        decoded = raw.decode(encoding)
    reader = csv.DictReader(decoded.splitlines())
    columns = list(reader.fieldnames or [])
    rows = [
        {str(key): value or "" for key, value in row.items() if key is not None}
        for row in reader
    ]
    return columns, rows, encoding


def normalize_text(value: str) -> str:
    return " ".join(unicodedata.normalize("NFC", value).casefold().split())


def _json_write(path: Path, payload: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )


def _relative_path(path: Path) -> str:
    try:
        return str(path.resolve().relative_to(ROOT))
    except ValueError:
        return str(path)


def _csv_write(path: Path, rows: list[dict[str, Any]], columns: list[str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=columns, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)


class _UnionFind:
    def __init__(self, size: int) -> None:
        self.parent = list(range(size))
        self.rank = [0] * size

    def find(self, item: int) -> int:
        if self.parent[item] != item:
            self.parent[item] = self.find(self.parent[item])
        return self.parent[item]

    def union(self, left: int, right: int) -> None:
        left_root = self.find(left)
        right_root = self.find(right)
        if left_root == right_root:
            return
        if self.rank[left_root] < self.rank[right_root]:
            left_root, right_root = right_root, left_root
        self.parent[right_root] = left_root
        if self.rank[left_root] == self.rank[right_root]:
            self.rank[left_root] += 1


def _duplicate_analysis(
    rows: list[dict[str, str]],
) -> tuple[dict[str, list[int]], list[tuple[int, int, float]]]:
    by_text: dict[str, list[int]] = defaultdict(list)
    for index, row in enumerate(rows):
        key = normalize_text(row.get("text", ""))
        if key:
            by_text[key].append(index)

    unique_texts = list(by_text)
    near_pairs: list[tuple[int, int, float]] = []
    for left_index, left in enumerate(unique_texts):
        if len(left) < 14:
            continue
        left_length = len(left)
        for right in unique_texts[left_index + 1 :]:
            if len(right) < 14:
                continue
            if min(left_length, len(right)) / max(left_length, len(right)) < 0.78:
                continue
            matcher = difflib.SequenceMatcher(None, left, right, autojunk=False)
            if matcher.quick_ratio() < 0.90:
                continue
            ratio = matcher.ratio()
            if ratio >= 0.90:
                near_pairs.append(
                    (by_text[left][0], by_text[right][0], round(ratio, 4))
                )
    return by_text, near_pairs


def _audit_existing_datasets(target_texts: set[str]) -> dict[str, Any]:
    audit: dict[str, Any] = {"files_scanned": [], "exact_normalized_overlaps": []}
    try:
        import openpyxl
    except ImportError:
        openpyxl = None
    try:
        import pyarrow as pa
        from pyarrow import ipc
    except ImportError:
        pa = None

    files = sorted(path for path in (ROOT / "datasets").rglob("*") if path.is_file())
    for path in files:
        if path.name == SOURCE_PATH.name and path.resolve() == SOURCE_PATH.resolve():
            continue
        if path.name == ".gitkeep":
            continue
        try:
            path.resolve().relative_to(OUTPUT_DIR.resolve())
        except ValueError:
            pass
        else:
            continue
        file_texts: set[str] = set()
        row_count = 0
        columns_found: set[str] = set()
        try:
            suffix = path.suffix.casefold()
            if suffix == ".csv":
                with path.open(encoding="utf-8-sig", newline="") as stream:
                    reader = csv.DictReader(stream)
                    for row in reader:
                        row_count += 1
                        for column, value in row.items():
                            if (
                                column
                                and column.casefold() in TEXT_COLUMNS
                                and value
                            ):
                                columns_found.add(column)
                                normalized = normalize_text(value)
                                if normalized:
                                    file_texts.add(normalized)
            elif suffix in {".txt", ".tsv", ""}:
                with path.open(encoding="utf-8-sig") as stream:
                    for line in stream:
                        row_count += 1
                        fields = line.rstrip("\r\n").split("\t", 1)
                        message = fields[-1] if len(fields) > 1 else fields[0]
                        normalized = normalize_text(message)
                        if normalized:
                            file_texts.add(normalized)
                columns_found.add("tab_separated_message" if suffix else "line_text")
            elif suffix == ".xlsx" and openpyxl is not None:
                workbook = openpyxl.load_workbook(path, read_only=True, data_only=True)
                for sheet in workbook.worksheets:
                    values = sheet.iter_rows(values_only=True)
                    headers = next(values, ())
                    text_indexes = [
                        index
                        for index, header in enumerate(headers)
                        if header is not None and str(header).casefold() in TEXT_COLUMNS
                    ]
                    columns_found.update(str(headers[index]) for index in text_indexes)
                    for row in values:
                        row_count += 1
                        for index in text_indexes:
                            if index < len(row) and row[index]:
                                normalized = normalize_text(str(row[index]))
                                if normalized:
                                    file_texts.add(normalized)
                workbook.close()
            elif suffix == ".arrow" and pa is not None:
                with path.open("rb") as stream:
                    try:
                        table = ipc.open_stream(stream).read_all()
                    except (pa.ArrowInvalid, pa.ArrowIOError):
                        stream.seek(0)
                        table = ipc.open_file(stream).read_all()
                row_count = table.num_rows
                for column in table.column_names:
                    if column.casefold() in TEXT_COLUMNS:
                        columns_found.add(column)
                        file_texts.update(
                            normalize_text(value)
                            for value in table[column].to_pylist()
                            if value
                        )
            else:
                continue
        except (OSError, UnicodeError, csv.Error, ValueError, ImportError) as error:
            audit["files_scanned"].append(
                {
                    "path": str(path.relative_to(ROOT)),
                    "status": "read_error",
                    "error": str(error),
                }
            )
            continue

        hits = sorted(target_texts.intersection(file_texts))
        audit["files_scanned"].append(
            {
                "path": str(path.relative_to(ROOT)),
                "rows": row_count,
                "text_columns_checked": sorted(columns_found),
                "status": "scanned",
            }
        )
        if hits:
            audit["exact_normalized_overlaps"].append(
                {
                    "path": str(path.relative_to(ROOT)),
                    "unique_message_count": len(hits),
                    "examples": hits[:5],
                }
            )
    audit["overlap_definition"] = (
        "NFC-normalized, case-folded, whitespace-collapsed exact message equality; "
        "near/semantic overlap with existing datasets was not assessed."
    )
    return audit


def _category_label_audit(rows: list[dict[str, str]]) -> list[dict[str, Any]]:
    interpretation = {
        "job_scam": "Category name alleges a scam; message-level fraud is unverified.",
        "electricity_scam": "Category name alleges a scam; message-level fraud is unverified.",
        "kyc_phishing": "Category name alleges phishing; message-level fraud is unverified.",
        "lottery": "Prize/lottery solicitation; fraud cannot be confirmed from category alone.",
        "loan": "Loan solicitation may be fraudulent or ordinary advertising; ambiguous.",
        "investment_betting": "Investment/betting promotion; may be spam without being fraud.",
        "promotion": "Ordinary advertising/promotional spam; not inherently a scam.",
        "bank_alert": "Bank notification category; includes no message-level verified provenance.",
        "otp": "OTP-related messages; category includes legitimate and potentially unsafe contexts.",
        "community": "Community information; not inherently scam-related.",
        "personal": "Personal communication; not inherently scam-related.",
        "school_work": "School/work communication; not inherently scam-related.",
        "service": "Service notification; not inherently scam-related.",
    }
    counts: dict[str, Counter[str]] = defaultdict(Counter)
    scripts: dict[str, Counter[str]] = defaultdict(Counter)
    for row in rows:
        category = row.get("category", "").strip() or "(missing)"
        label = row.get("label", "").strip().casefold() or "(missing)"
        counts[category][label] += 1
        scripts[category][row.get("script", "").strip() or "(missing)"] += 1
    return [
        {
            "category": category,
            "label_counts": dict(sorted(counts[category].items())),
            "script_counts": dict(sorted(scripts[category].items())),
            "interpretation": interpretation.get(
                category,
                "Category semantics are unclear; do not treat as verified fraud.",
            ),
            "fraud_label_verified": False,
        }
        for category in sorted(counts)
    ]


def _split_groups(rows: list[dict[str, str]], near_pairs: list[tuple[int, int, float]]) -> tuple[list[str], dict[str, Any]]:
    union_find = _UnionFind(len(rows))
    template_first: dict[str, int] = {}
    for index, row in enumerate(rows):
        template = row.get("template_id", "").strip()
        if template:
            if template in template_first:
                union_find.union(index, template_first[template])
            else:
                template_first[template] = index

    text_first: dict[str, int] = {}
    for index, row in enumerate(rows):
        text_key = normalize_text(row.get("text", ""))
        if text_key:
            if text_key in text_first:
                union_find.union(index, text_first[text_key])
            else:
                text_first[text_key] = index
    for left, right, _ in near_pairs:
        union_find.union(left, right)

    root_to_group: dict[int, str] = {}
    groups: list[str] = []
    for index in range(len(rows)):
        root = union_find.find(index)
        if root not in root_to_group:
            root_to_group[root] = f"group-{len(root_to_group) + 1:04d}"
        groups.append(root_to_group[root])

    split_by_group: dict[str, set[str]] = defaultdict(set)
    for group, row in zip(groups, rows):
        split_by_group[group].add(row.get("split", "").strip().casefold())
    leaking = sorted(
        group for group, splits in split_by_group.items() if len(splits) > 1
    )
    info = {
        "group_count": len(set(groups)),
        "template_ids_grouped": True,
        "near_duplicate_pairs_grouped": len(near_pairs),
        "groups_crossing_supplied_splits": len(leaking),
        "crossing_group_ids": leaking[:20],
    }
    return groups, info


def _assign_splits(
    rows: list[dict[str, str]], groups: list[str], group_audit: dict[str, Any]
) -> tuple[list[str], str]:
    present = {row.get("split", "").strip().casefold() for row in rows}
    can_reuse = (
        not group_audit["groups_crossing_supplied_splits"]
        and {"train", "validation", "test"}.issubset(present)
    )
    if can_reuse:
        return [row["split"].strip().casefold() for row in rows], "reused_existing_grouped_split"
    from sklearn.model_selection import GroupShuffleSplit

    labels = [row["label"].strip().casefold() for row in rows]
    target_counts = Counter(labels)
    best: tuple[float, list[str]] | None = None
    for seed in range(100):
        first = GroupShuffleSplit(n_splits=1, test_size=0.20, random_state=seed)
        remaining_indices, test_indices = next(
            first.split(range(len(rows)), labels, groups=groups)
        )
        remaining_groups = [groups[index] for index in remaining_indices]
        second = GroupShuffleSplit(
            n_splits=1, test_size=0.1875, random_state=seed + 100
        )
        train_local, validation_local = next(
            second.split(
                range(len(remaining_indices)),
                [labels[index] for index in remaining_indices],
                groups=remaining_groups,
            )
        )
        assignments = [""] * len(rows)
        for index in train_local:
            assignments[remaining_indices[index]] = "train"
        for index in validation_local:
            assignments[remaining_indices[index]] = "validation"
        for index in test_indices:
            assignments[index] = "test"
        if any(
            len({labels[index] for index, split in enumerate(assignments) if split == name}) < 2
            for name in ("train", "validation", "test")
        ):
            continue
        score = 0.0
        for name, target_fraction in (
            ("train", 0.70),
            ("validation", 0.15),
            ("test", 0.15),
        ):
            selected = [
                index for index, split in enumerate(assignments) if split == name
            ]
            score += abs(len(selected) / max(len(rows), 1) - target_fraction)
            for label, target_count in target_counts.items():
                actual = sum(labels[index] == label for index in selected)
                expected = target_count * target_fraction
                score += abs(actual - expected) / max(target_count, 1)
        if best is None or score < best[0]:
            best = (score, assignments)
    if best is None:
        raise ValueError(
            "Unable to form train/validation/test partitions with both labels "
            "while keeping template/near-duplicate groups intact."
        )
    return best[1], "regenerated_grouped_split_after_supplied_split_audit"


def audit_and_prepare(source_path: Path = SOURCE_PATH) -> dict[str, Any]:
    columns, source_rows, encoding = _read_csv(source_path)
    missing_columns = sorted(REQUIRED_COLUMNS.difference(columns))
    if missing_columns and source_rows:
        raise ValueError(f"Dataset is missing required columns: {missing_columns}")

    missing_values = {
        column: sum(not row.get(column, "").strip() for row in source_rows)
        for column in columns
    }
    raw_label_counts = Counter(row.get("label", "").strip().casefold() for row in source_rows)
    category_counts = Counter(row.get("category", "").strip() or "(missing)" for row in source_rows)
    script_counts = Counter(row.get("script", "").strip() or "(missing)" for row in source_rows)
    supplied_split_counts = Counter(row.get("split", "").strip().casefold() or "(missing)" for row in source_rows)
    template_counts = Counter(
        row.get("template_id", "").strip()
        for row in source_rows
        if row.get("template_id", "").strip()
    )
    by_text, near_pairs = _duplicate_analysis(source_rows)

    conflict_keys = {
        key
        for key, indices in by_text.items()
        if len({source_rows[index].get("label", "").strip().casefold() for index in indices}) > 1
    }
    duplicate_groups = [
        {
            "message_key": key,
            "row_count": len(indices),
            "source_row_ids": [source_rows[index].get("id", "") for index in indices],
            "labels": sorted(
                {source_rows[index].get("label", "").strip().casefold() for index in indices}
            ),
        }
        for key, indices in by_text.items()
        if len(indices) > 1
    ]
    split_by_template: dict[str, set[str]] = defaultdict(set)
    for row in source_rows:
        template = row.get("template_id", "").strip()
        if template:
            split_by_template[template].add(row.get("split", "").strip().casefold())
    template_train_test_overlap = sorted(
        template
        for template, splits in split_by_template.items()
        if "train" in splits and "test" in splits
    )
    marathi_characters = sum(
        "\u0900" <= char <= "\u097f" for row in source_rows for char in row.get("text", "")
    )
    nfc_changes = sum(
        unicodedata.normalize("NFC", row.get("text", "")) != row.get("text", "")
        for row in source_rows
    )
    source_audit = {
        "source": _relative_path(source_path),
        "encoding": encoding,
        "utf8_decode_success": True,
        "columns": columns,
        "column_count": len(columns),
        "row_count": len(source_rows),
        "missing_values_by_column": missing_values,
        "label_distribution": dict(sorted(raw_label_counts.items())),
        "category_distribution": dict(sorted(category_counts.items())),
        "script_distribution": dict(sorted(script_counts.items())),
        "provided_split_distribution": dict(sorted(supplied_split_counts.items())),
        "unique_nonempty_template_ids": len(template_counts),
        "template_id_row_counts": dict(sorted(template_counts.items())),
        "template_ids_in_both_train_and_test": template_train_test_overlap,
        "template_id_train_test_leakage": bool(template_train_test_overlap),
        "exact_duplicate_text_groups": len(duplicate_groups),
        "exact_duplicate_rows_beyond_first": sum(
            group["row_count"] - 1 for group in duplicate_groups
        ),
        "exact_duplicate_groups": duplicate_groups[:100],
        "conflicting_label_group_count": len(conflict_keys),
        "conflicting_label_groups": [
            group for group in duplicate_groups if group["message_key"] in conflict_keys
        ][:100],
        "near_duplicate_pair_count": len(near_pairs),
        "near_duplicate_similarity_threshold": 0.90,
        "near_duplicate_pairs_across_template_ids": sum(
            source_rows[left].get("template_id", "").strip()
            != source_rows[right].get("template_id", "").strip()
            for left, right, _ in near_pairs
        ),
        "near_duplicate_pairs_across_supplied_splits": sum(
            source_rows[left].get("split", "").strip().casefold()
            != source_rows[right].get("split", "").strip().casefold()
            for left, right, _ in near_pairs
        ),
        "near_duplicate_pair_examples": [
            {
                "left_id": source_rows[left].get("id", ""),
                "right_id": source_rows[right].get("id", ""),
                "left_text": source_rows[left].get("text", ""),
                "right_text": source_rows[right].get("text", ""),
                "similarity": score,
            }
            for left, right, score in near_pairs[:50]
        ],
        "synthetic_or_template_generated_assessment": {
            "likely": bool(template_counts),
            "evidence": [
                f"{len(template_counts)} template IDs are supplied",
                "some template IDs have repeated rows",
                "messages show structured variation in names, amounts, dates, and placeholders",
            ],
            "certainty": "inferred from dataset structure; source provenance is not independently verified",
        },
        "unicode_quality": {
            "decode_errors": 0,
            "marathi_devanagari_codepoints": marathi_characters,
            "rows_changed_by_nfc_normalization": nfc_changes,
            "nfc_normalized": True,
            "romanized_text_preserved": True,
        },
    }
    target_keys = {normalize_text(row.get("text", "")) for row in source_rows}
    target_keys.discard("")
    source_audit["overlap_with_existing_datasets"] = _audit_existing_datasets(target_keys)
    _json_write(REPORT_DIR / "dataset_audit.json", source_audit)

    category_audit = _category_label_audit(source_rows)
    _csv_write(
        REPORT_DIR / "category_label_audit.csv",
        [
            {
                **row,
                "label_counts": json.dumps(
                    row["label_counts"], ensure_ascii=False, sort_keys=True
                ),
                "script_counts": json.dumps(
                    row["script_counts"], ensure_ascii=False, sort_keys=True
                ),
            }
            for row in category_audit
        ],
        ["category", "label_counts", "script_counts", "interpretation", "fraud_label_verified"],
    )

    groups, group_audit = _split_groups(source_rows, near_pairs)
    cleaned: list[dict[str, Any]] = []
    excluded: list[dict[str, Any]] = []
    seen: dict[str, list[int]] = defaultdict(list)
    for index, source_row in enumerate(source_rows):
        row = dict(source_row)
        row["text"] = unicodedata.normalize("NFC", row.get("text", "")).strip()
        row["label"] = row.get("label", "").strip().casefold()
        row["source"] = _relative_path(source_path)
        row["source_row"] = index + 2
        row["split_group"] = groups[index]
        row["text_normalized_key"] = normalize_text(row["text"])
        row["exclusion_reason"] = ""
        if not row["text"]:
            row["exclusion_reason"] = "empty_message"
        elif row["label"] not in {"spam", "ham"}:
            row["exclusion_reason"] = "missing_or_unknown_label"
        elif row["text_normalized_key"] in conflict_keys:
            row["exclusion_reason"] = "conflicting_labels_for_duplicate_text"
        elif seen[row["text_normalized_key"]]:
            row["exclusion_reason"] = "duplicate_normalized_text"
        else:
            seen[row["text_normalized_key"]].append(index)
        if row["exclusion_reason"]:
            excluded.append(row)
        else:
            cleaned.append(row)

    # Apply the same grouped split decision to eligible rows only.
    eligible_groups = [row["split_group"] for row in cleaned]
    eligible_group_audit = dict(group_audit)
    eligible_split_values: dict[str, set[str]] = defaultdict(set)
    for row in cleaned:
        eligible_split_values[row["split_group"]].add(row["split"].strip().casefold())
    eligible_group_audit["groups_crossing_supplied_splits"] = sum(
        len(splits) > 1 for splits in eligible_split_values.values()
    )
    split_assignment_error = None
    try:
        assignments, split_strategy = _assign_splits(
            cleaned, eligible_groups, eligible_group_audit
        ) if cleaned else ([], "no_eligible_rows")
    except ValueError as error:
        assignments = [""] * len(cleaned)
        split_strategy = "not_assigned_insufficient_grouped_data"
        split_assignment_error = str(error)
    for row, split in zip(cleaned, assignments):
        row["split"] = split
        row["exclusion_reason"] = ""
    for row in excluded:
        row["split"] = row.get("split", "").strip().casefold()

    all_columns = list(dict.fromkeys(columns + [
        "source", "source_row", "split_group", "text_normalized_key", "exclusion_reason"
    ]))
    processed_columns = [
        column for column in all_columns if column != "exclusion_reason"
    ]
    _csv_write(OUTPUT_DIR / "cleaned_messages.csv", cleaned, processed_columns)
    _csv_write(OUTPUT_DIR / "excluded_rows.csv", excluded, all_columns)
    partitions: dict[str, list[dict[str, Any]]] = {
        name: [row for row in cleaned if row["split"] == name]
        for name in ("train", "validation", "test")
    }
    for name, partition in partitions.items():
        _csv_write(OUTPUT_DIR / f"{name}.csv", partition, processed_columns)

    split_group_sets = {
        name: {row["split_group"] for row in partition}
        for name, partition in partitions.items()
    }
    summary = {
        "source": _relative_path(source_path),
        "label_task": "experimental spam-versus-ham detection; not verified scam detection",
        "class_meanings": {"ham": "dataset-labeled ham", "spam": "dataset-labeled spam"},
        "fraud_labels_verified": False,
        "category_label_audit": category_audit,
        "row_counts": {
            "source": len(source_rows),
            "cleaned_eligible": len(cleaned),
            "excluded": len(excluded),
            "train": len(partitions["train"]),
            "validation": len(partitions["validation"]),
            "test": len(partitions["test"]),
        },
        "class_distribution": {
            name: dict(sorted(Counter(row["label"] for row in values).items()))
            for name, values in [
                ("source", source_rows),
                ("cleaned", cleaned),
                *partitions.items(),
            ]
        },
        "exclusion_reason_counts": dict(
            Counter(row["exclusion_reason"] for row in excluded)
        ),
        "grouping": {
            **group_audit,
            "eligible_groups_crossing_supplied_splits": eligible_group_audit[
                "groups_crossing_supplied_splits"
            ],
            "split_strategy": split_strategy,
            "split_assignment_error": split_assignment_error,
            "training_ready": (
                bool(partitions["train"])
                and bool(partitions["validation"])
                and bool(partitions["test"])
            ),
            "split_group_overlap": {
                f"{left}_vs_{right}": bool(split_group_sets[left] & split_group_sets[right])
                for left, right in (
                    ("train", "validation"),
                    ("train", "test"),
                    ("validation", "test"),
                )
            },
        },
        "feature_policy": {
            "model_input": ["text"],
            "excluded_predictive_fields": [
                "id",
                "category",
                "script",
                "template_id",
                "split",
                "source",
                "source_row",
                "split_group",
                "label",
            ],
            "unicode_normalization": "NFC",
        },
        "test_set": {
            "reserved_before_model_selection": True,
            "real_world_independent_test_available": False,
            "limitation": (
                "The held-out test is a dataset-provided or grouped synthetic/template "
                "partition; no independent real-world test set was supplied."
            ),
        },
        "generated_on": date.today().isoformat(),
    }
    _json_write(OUTPUT_DIR / "data_summary.json", summary)
    return {"dataset_audit": source_audit, "data_summary": summary}


def main() -> None:
    result = audit_and_prepare()
    print(json.dumps(result["data_summary"]["row_counts"], indent=2))
    print(f"Dataset audit: {REPORT_DIR / 'dataset_audit.json'}")
    print(f"Prepared data: {OUTPUT_DIR}")


if __name__ == "__main__":
    main()
