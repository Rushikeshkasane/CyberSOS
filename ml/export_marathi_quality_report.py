
import pandas as pd
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent

INPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_review.csv"
)

OUTPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_quality_report.csv"
)

df = pd.read_csv(INPUT_FILE)

df["message"] = df["message"].fillna("").astype(str)

def repetition_ratio(text):
    words = text.lower().split()

    if not words:
        return 0

    return 1 - len(set(words)) / len(words)

df["repetition_ratio"] = df["message"].apply(repetition_ratio)

df["word_count"] = df["message"].apply(
    lambda x: len(x.split())
)

df["quality_flag"] = "Review"

df.loc[
    df["repetition_ratio"] > 0.5,
    "quality_flag"
] = "High repetition"

df.loc[
    df["message"].duplicated(keep=False),
    "quality_flag"
] = "Duplicate"

df.loc[
    (df["repetition_ratio"] > 0.5) &
    df["message"].duplicated(keep=False),
    "quality_flag"
] = "Duplicate and high repetition"

df.to_csv(OUTPUT_FILE, index=False, encoding="utf-8-sig")

print("Quality report generated.")
print("Total records:", len(df))
print("\nQuality flags:")
print(df["quality_flag"].value_counts())

print("\nSaved:", OUTPUT_FILE)
