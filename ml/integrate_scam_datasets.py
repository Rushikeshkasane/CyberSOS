
from datasets import load_from_disk
from pathlib import Path
import pandas as pd

# --------------------------------
# 1. Configuration
# --------------------------------

INPUT_PATH = Path("datasets/raw/scamshield")
OUTPUT_PATH = Path("datasets/processed/combined_scam_dataset.csv")

print("Loading ScamShield dataset...")

# --------------------------------
# 2. Load dataset
# --------------------------------

dataset = load_from_disk(str(INPUT_PATH))

records = []

# --------------------------------
# 3. Process all dataset splits
# --------------------------------

for split_name, split_data in dataset.items():

    print(f"Processing {split_name} split...")

    for row in split_data:

        message = row.get("text")
        label = row.get("is_scam")

        # Skip missing or empty messages
        if (
            not isinstance(message, str)
            or not message.strip()
            or message.strip().lower() in {"nan", "none", "null"}
        ):
            continue

        # Accept only valid binary labels
        if label not in [0, 1]:
            continue

        language = row.get("language") or "Unknown"
        category = row.get("head2_scam_intent") or "Uncategorized"
        source = row.get("source_dataset") or "ScamShield"

        records.append({
            "original_id": row.get("id"),
            "message": message.strip(),
            "label": int(label),
            "language": language,
            "scam_category": category,
            "data_source": source,
            "data_type": "unspecified",
            "split": split_name,
            "split_group": row.get("split_group")
        })

# --------------------------------
# 4. Create DataFrame
# --------------------------------

df = pd.DataFrame(records)

# --------------------------------
# 5. Additional cleaning
# --------------------------------

# Remove missing messages
df = df.dropna(subset=["message"])

# Remove empty messages
df = df[df["message"].str.strip() != ""]

# Remove invalid labels
df = df[df["label"].isin([0, 1])]

# --------------------------------
# 6. Save processed dataset
# --------------------------------

OUTPUT_PATH.parent.mkdir(parents=True, exist_ok=True)

df.to_csv(
    OUTPUT_PATH,
    index=False,
    encoding="utf-8-sig"
)

# --------------------------------
# 7. Display final report
# --------------------------------

print("\n" + "=" * 50)
print("SCAM DATASET INTEGRATION COMPLETED")
print("=" * 50)

print("\nTotal records:", len(df))

print("\nDuplicate messages:",
      df["message"].duplicated().sum())

print("\nMissing values:")
print(df.isnull().sum())

print("\nLanguage distribution:")
print(df["language"].value_counts())

print("\nLabel distribution:")
print(df["label"].value_counts().sort_index())

print("\nSplit distribution:")
print(df["split"].value_counts())

print("\nScam category distribution:")
print(df["scam_category"].value_counts())

print("\nFinal columns:")
print(df.columns.tolist())

print("\nSaved at:", OUTPUT_PATH)
