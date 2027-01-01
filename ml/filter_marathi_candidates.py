
import pandas as pd
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent

INPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_review.csv"
)

OUTPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_candidates.csv"
)

EXCLUDED_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_excluded_for_review.csv"
)

df = pd.read_csv(INPUT_FILE)

df["message"] = df["message"].fillna("").astype(str).str.strip()

def repetition_ratio(text):
    words = text.lower().split()

    if not words:
        return 0

    return 1 - len(set(words)) / len(words)

df["repetition_ratio"] = df["message"].apply(repetition_ratio)

# Identify duplicate messages.
duplicate_mask = df["message"].duplicated(keep="first")

# Identify high repetition.
repetition_mask = df["repetition_ratio"] > 0.5

# Exclude suspicious records from candidate file.
exclude_mask = duplicate_mask | repetition_mask

candidates = df[~exclude_mask].copy()
excluded = df[exclude_mask].copy()

# Do not assign new labels automatically.
candidates["review_status"] = "Pending manual review"

candidates.to_csv(
    OUTPUT_FILE,
    index=False,
    encoding="utf-8-sig"
)

excluded.to_csv(
    EXCLUDED_FILE,
    index=False,
    encoding="utf-8-sig"
)

print("\n========== FILTERING RESULTS ==========")

print("Original records:", len(df))
print("Candidate records:", len(candidates))
print("Excluded records:", len(excluded))

print("\nCandidate original labels:")
print(candidates["original_label"].value_counts())

print("\nCandidate class distribution:")
print(candidates["class_3"].value_counts(dropna=False))

print("\nFiles saved successfully.")
print("Candidates:", OUTPUT_FILE)
print("Excluded:", EXCLUDED_FILE)
