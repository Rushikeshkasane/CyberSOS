
import pandas as pd
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent

INPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "raw" / "data-augmented.csv"
)

OUTPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_review.csv"
)

print("Loading Marathi dataset...")

df = pd.read_csv(INPUT_FILE)

# Keep only records containing Marathi translations.
df = df[["labels", "text", "text_mr"]].copy()

df = df.dropna(subset=["labels", "text", "text_mr"])

df["text_mr"] = df["text_mr"].astype(str).str.strip()
df["text"] = df["text"].astype(str).str.strip()

df = df[df["text_mr"] != ""]

# Preserve original labels for review.
df["original_label"] = df["labels"].str.lower().str.strip()

# Ham is provisionally mapped to Legitimate.
# Spam requires manual classification.
df["class_3"] = df["original_label"].map({
    "ham": 0,
    "spam": pd.NA
})

df["language"] = "Marathi"
df["script"] = "Devanagari / Mixed"
df["data_source"] = "data-augmented.csv"
df["data_type"] = "translated"

# Keep both versions for manual checking.
df = df.rename(columns={
    "text": "original_english",
    "text_mr": "message"
})

# Add a column for manual review.
df["review_status"] = "Pending"

df = df[
    [
        "message",
        "original_english",
        "original_label",
        "class_3",
        "language",
        "script",
        "data_source",
        "data_type",
        "review_status"
    ]
]

OUTPUT_FILE.parent.mkdir(parents=True, exist_ok=True)

df.to_csv(OUTPUT_FILE, index=False, encoding="utf-8-sig")

print("\nPreparation completed!")
print("Total records:", len(df))
print("\nOriginal label distribution:")
print(df["original_label"].value_counts())

print("\nCyberSOS class distribution:")
print(df["class_3"].value_counts(dropna=False))

print("\nSaved to:", OUTPUT_FILE)
