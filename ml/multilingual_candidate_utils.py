import re
import unicodedata
from pathlib import Path

import numpy as np
import pandas as pd
from sklearn.model_selection import GroupShuffleSplit


BASE_DIR = Path(__file__).resolve().parent.parent
BASE_DATA_PATH = (
    BASE_DIR / "datasets" / "processed" / "combined_scam_dataset_3class.csv"
)
PREPARED_SEED_PATH = (
    BASE_DIR / "datasets" / "processed" / "multilingual_v2" / "prepared_seed.csv"
)
MODEL_DIR = BASE_DIR / "ml" / "models" / "multilingual_v2"
REPORT_DIR = BASE_DIR / "reports" / "multilingual_v2"
GROUP_SPLIT_RANDOM_STATE = 0


def normalize_language(value):
    key = re.sub(r"[\s-]+", "_", str(value).strip().casefold())
    aliases = {
        "en": "English",
        "english": "English",
        "hi": "Hindi",
        "hindi": "Hindi",
        "mr": "Marathi",
        "marathi": "Marathi",
        "roman_marathi": "Romanized Marathi",
        "romanized_marathi": "Romanized Marathi",
        "marathi_roman": "Romanized Marathi",
        "hinglish": "Hinglish",
    }
    return aliases.get(key, str(value).strip())


def normalize_text(value):
    normalized = unicodedata.normalize("NFKC", str(value)).casefold()
    return re.sub(r"\s+", " ", normalized).strip()


def load_scam_data():
    if not BASE_DATA_PATH.is_file():
        raise FileNotFoundError(f"Existing labelled dataset not found: {BASE_DATA_PATH}")

    frame = pd.read_csv(BASE_DATA_PATH, encoding="utf-8-sig")
    required = {
        "original_id",
        "message",
        "class_3",
        "language",
        "data_source",
        "data_type",
        "split",
        "split_group",
    }
    missing = required.difference(frame.columns)
    if missing:
        raise ValueError(f"Existing dataset is missing columns: {sorted(missing)}")

    frame["class_3"] = pd.to_numeric(frame["class_3"], errors="raise")
    if frame["class_3"].isna().any():
        raise ValueError("Existing labelled dataset contains missing class_3 values.")
    if not set(frame["class_3"].unique()).issubset({0, 1, 2}):
        raise ValueError("Existing dataset has class_3 values outside 0, 1, and 2.")
    if frame["split"].isna().any() or not set(frame["split"]).issubset(
        {"train", "validation", "test"}
    ):
        raise ValueError("Existing dataset has missing or unrecognized split values.")

    frame = frame[frame["class_3"].isin([0, 2])].copy()
    frame["target"] = frame["class_3"].map({0: 0, 2: 1}).astype(int)
    frame["text"] = frame["message"].astype(str).str.strip()
    frame["language"] = frame["language"].map(normalize_language)
    frame["source"] = frame["data_source"].fillna("Unknown").astype(str)
    frame["group_id"] = frame["split_group"].fillna("").astype(str)
    frame["is_synthetic"] = (
        frame["data_type"]
        .fillna("")
        .astype(str)
        .str.casefold()
        .str.contains("synthetic")
        | frame["source"].str.casefold().str.contains("synthetic")
    )
    missing_groups = frame["group_id"].str.strip().eq("")
    frame.loc[missing_groups, "group_id"] = (
        "record:" + frame.loc[missing_groups, "original_id"].astype(str)
    )
    if frame["text"].eq("").any():
        raise ValueError("Existing labelled dataset contains empty message text.")
    if frame["original_id"].isna().any():
        raise ValueError("Existing labelled dataset contains missing original_id values.")
    return frame.reset_index(drop=True)


def assign_group_components(frame):
    """Keep source/scenario groups and exact normalized duplicates together."""
    parent = np.arange(len(frame), dtype=np.int64)
    rank = np.zeros(len(frame), dtype=np.int8)

    def find(index):
        while parent[index] != index:
            parent[index] = parent[parent[index]]
            index = parent[index]
        return index

    def union(first, second):
        first_root = find(first)
        second_root = find(second)
        if first_root == second_root:
            return
        if rank[first_root] < rank[second_root]:
            first_root, second_root = second_root, first_root
        parent[second_root] = first_root
        if rank[first_root] == rank[second_root]:
            rank[first_root] += 1

    seen = {}
    for index, row in enumerate(frame.itertuples(index=False)):
        group_id = str(row.group_id)
        text_key = normalize_text(row.text)
        for key in (("group", group_id), ("text", text_key)):
            previous = seen.setdefault(key, index)
            union(index, previous)

    roots = [find(index) for index in range(len(frame))]
    return pd.Series(
        [f"component:{root}" for root in roots],
        index=frame.index,
        dtype="string",
    )


def grouped_train_validation(frame):
    """Split non-test records by source/scenario group and exact text."""
    eligible = frame[frame["split"].isin(["train", "validation"])].copy()
    if eligible.empty:
        raise ValueError("No non-test rows are available for model development.")

    eligible["group_component"] = assign_group_components(eligible)
    splitter = GroupShuffleSplit(
        n_splits=1,
        test_size=0.20,
        random_state=GROUP_SPLIT_RANDOM_STATE,
    )
    train_positions, validation_positions = next(
        splitter.split(
            eligible["text"],
            eligible["target"],
            groups=eligible["group_component"],
        )
    )
    train = eligible.iloc[train_positions].copy()
    validation = eligible.iloc[validation_positions].copy()
    validation = validation[~validation["is_synthetic"]].copy()
    train_groups = set(train["group_component"])
    validation_groups = set(validation["group_component"])
    if train_groups.intersection(validation_groups):
        raise RuntimeError("Grouped validation split leaked a group across partitions.")
    if train["target"].nunique() != 2 or validation["target"].nunique() != 2:
        raise ValueError(
            "The non-synthetic grouped validation partition must contain scam "
            "and legitimate examples."
        )
    return train, validation
