import pandas as pd
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent

INPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_candidates.csv"
)

OUTPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_manual_review_sample.csv"
)

df = pd.read_csv(INPUT_FILE)

samples = []

for label in ["ham", "spam"]:
    group = df[df["original_label"] == label]

    selected = group.sample(
        n=min(50, len(group)),
        random_state=42
    )

    samples.append(selected)

review_df = pd.concat(samples, ignore_index=True)

review_df = review_df[
    [
        "message",
        "original_english",
        "original_label",
        "class_3",
        "language",
        "script"
    ]
]

review_df["translation_quality"] = ""
review_df["meaning_preserved"] = ""
review_df["reviewer_notes"] = ""

review_df.to_csv(
    OUTPUT_FILE,
    index=False,
    encoding="utf-8-sig"
)

print("Manual review sample created!")
print("Total records:", len(review_df))
print("\nLabel distribution:")
print(review_df["original_label"].value_counts())
print("\nSaved to:", OUTPUT_FILE)