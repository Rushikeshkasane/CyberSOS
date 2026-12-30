import pandas as pd
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent

MAIN_PATH = BASE_DIR / "datasets/processed/combined_scam_dataset_3class.csv"
MARATHI_PATH = BASE_DIR / "datasets/marathi/raw/marathi_scam_training_seed.csv"
OUTPUT_PATH = BASE_DIR / "datasets/processed/combined_scam_dataset_3class_experimental.csv"

CLASS_NAMES = {
    0: "Legitimate",
    1: "General Spam",
    2: "Scam/Fraud"
}

print("Loading existing three-class dataset...")
main_df = pd.read_csv(MAIN_PATH)

print("Loading Marathi starter dataset...")
marathi_df = pd.read_csv(MARATHI_PATH)

required = ["message", "class_3", "language", "class_name"]

for column in required:
    if column not in marathi_df.columns:
        raise ValueError(f"Missing Marathi column: {column}")

if marathi_df[required].isnull().any().any():
    raise ValueError("Marathi dataset contains missing required values.")

marathi_df["class_3"] = pd.to_numeric(
    marathi_df["class_3"], errors="raise"
).astype(int)

if not set(marathi_df["class_3"]).issubset({0, 1, 2}):
    raise ValueError("Invalid Marathi class labels.")

for _, row in marathi_df.iterrows():
    expected = CLASS_NAMES[row["class_3"]].replace(" ", "")
    actual = str(row["class_name"]).replace(" ", "")

    if expected.lower() != actual.lower():
        raise ValueError(
            f"Class mismatch: {row['class_name']} for label {row['class_3']}"
        )

# Keep the original dataset unchanged.
# Add Marathi examples to training only.
marathi_df["label"] = (marathi_df["class_3"] != 0).astype(int)
marathi_df["original_id"] = [
    f"marathi_seed_{i:04d}" for i in range(1, len(marathi_df) + 1)
]
marathi_df["data_type"] = "synthetic_unverified"
marathi_df["split"] = "train"
marathi_df["split_group"] = marathi_df["original_id"]

# Ensure both datasets have compatible columns.
for column in main_df.columns:
    if column not in marathi_df.columns:
        marathi_df[column] = "Unknown"

for column in marathi_df.columns:
    if column not in main_df.columns:
        main_df[column] = "Unknown"

marathi_df = marathi_df[main_df.columns]

combined_df = pd.concat(
    [main_df, marathi_df],
    ignore_index=True
)

OUTPUT_PATH.parent.mkdir(parents=True, exist_ok=True)
combined_df.to_csv(OUTPUT_PATH, index=False, encoding="utf-8-sig")

print("\nExperimental dataset created!")
print("Output:", OUTPUT_PATH)
print("Total records:", len(combined_df))

print("\nLanguage distribution:")
print(combined_df["language"].value_counts())

print("\nSplit distribution:")
print(combined_df["split"].value_counts())

print("\nMarathi verification status:")
print(
    combined_df[combined_df["language"] == "Marathi"]
    ["verification_status"].value_counts()
)

print("\nThree-class distribution:")
print(combined_df.groupby(["split", "class_3"]).size())

print("\nOriginal dataset was not modified.")
