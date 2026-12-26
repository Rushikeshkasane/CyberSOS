
import pandas as pd
from pathlib import Path

FILE = Path("datasets/processed/combined_scam_dataset.csv")

print("Loading integrated dataset...")
df = pd.read_csv(FILE)

print("\n1. Dataset shape:")
print(df.shape)

print("\n2. Missing values:")
print(df.isnull().sum())

print("\n3. Duplicate messages:")
print(df["message"].duplicated().sum())

print("\n4. Label distribution:")
print(df["label"].value_counts())

print("\n5. Language distribution:")
print(df["language"].value_counts())

print("\n6. Split distribution:")
print(df["split"].value_counts())

print("\n7. Scam categories:")
print(df["scam_category"].value_counts())

print("\n8. Label and category consistency:")
print(pd.crosstab(df["scam_category"], df["label"]))

print("\n9. Same messages across different splits:")
split_counts = df.groupby("message")["split"].nunique()
print("Messages appearing in multiple splits:",
      (split_counts > 1).sum())

print("\n10. Sample suspicious messages:")
print(
    df[
        (df["label"] == 0) &
        (df["scam_category"] != "Legitimate / Benign")
    ][["message", "label", "scam_category"]].head(10).to_string(index=False)
)

print("\nVerification completed.")
