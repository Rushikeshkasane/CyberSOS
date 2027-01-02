
import pandas as pd
import re
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent

INPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_review.csv"
)

df = pd.read_csv(INPUT_FILE)

def has_devanagari(text):
    return bool(re.search(r"[\u0900-\u097F]", str(text)))

def repeated_words(text):
    words = str(text).lower().split()

    if len(words) < 2:
        return False

    return any(
        words[i] == words[i + 1]
        for i in range(len(words) - 1)
    )

def repetition_ratio(text):
    words = str(text).lower().split()

    if not words:
        return 0

    return 1 - len(set(words)) / len(words)

df["has_devanagari"] = df["message"].apply(has_devanagari)
df["repeated_words"] = df["message"].apply(repeated_words)
df["repetition_ratio"] = df["message"].apply(repetition_ratio)

print("\n========== MARATHI DATASET QUALITY REPORT ==========")

print("\nTotal records:", len(df))

print("\nScript distribution:")
print(df["has_devanagari"].value_counts())

print("\nOriginal labels:")
print(df["original_label"].value_counts())

print("\nRecords with consecutive repeated words:")
print(df["repeated_words"].sum())

print("\nRecords with high repetition (ratio > 0.5):")
print((df["repetition_ratio"] > 0.5).sum())

print("\nDuplicate Marathi messages:")
print(df["message"].duplicated().sum())

print("\n========== SUSPICIOUS TRANSLATIONS ==========")

suspicious = df[
    (df["repeated_words"]) |
    (df["repetition_ratio"] > 0.5)
]

print(
    suspicious[
        ["message", "original_english", "original_label"]
    ].head(15).to_string(index=False)
)

print("\nInspection completed.")
