
import pandas as pd
from pathlib import Path

file_path = Path(
    "datasets/processed/combined_scam_dataset_3class.csv"
)

print("Loading three-class dataset...")

df = pd.read_csv(file_path)

print("\n1. Dataset Shape")
print(df.shape)

print("\n2. Missing Values")
print(df[["class_3", "class_name"]].isnull().sum())

print("\n3. Unique Class Values")
print(sorted(df["class_3"].unique()))

print("\n4. Class Distribution")
print(df["class_name"].value_counts())

print("\n5. Split Distribution")
print(pd.crosstab(df["split"], df["class_name"]))

print("\n6. Invalid Class Labels")
invalid = df[~df["class_3"].isin([0, 1, 2])]
print("Invalid records:", len(invalid))

print("\n7. Original Label Consistency")

expected = (
    (df["label"] == 0) & (df["class_3"] == 0)
) | (
    (df["label"] == 1) &
    (df["scam_category"] == "General Spam / Telemarketing") &
    (df["class_3"] == 1)
) | (
    (df["label"] == 1) &
    (df["scam_category"] != "General Spam / Telemarketing") &
    (df["class_3"] == 2)
)

print("Consistent records:", expected.sum())
print("Inconsistent records:", (~expected).sum())

print("\nVerification completed.")
