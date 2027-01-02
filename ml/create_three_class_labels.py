
import pandas as pd
from pathlib import Path

# Input dataset
input_file = Path("datasets/processed/combined_scam_dataset.csv")

# Output dataset (original will remain unchanged)
output_file = Path(
    "datasets/processed/combined_scam_dataset_3class.csv"
)

print("Loading combined dataset...")

df = pd.read_csv(input_file)

# Define three-class mapping
def assign_class(row):

    if row["label"] == 0:
        return 0

    elif row["scam_category"] == "General Spam / Telemarketing":
        return 1

    else:
        return 2


print("Creating three-class labels...")

df["class_3"] = df.apply(assign_class, axis=1)

# Class names
class_names = {
    0: "Legitimate",
    1: "General Spam",
    2: "Scam / Fraud"
}

df["class_name"] = df["class_3"].map(class_names)

# Display results
print("\nThree-Class Dataset Summary")
print("=" * 45)

print("\nClass distribution:")

print(
    df["class_name"].value_counts()
)

print("\nDistribution by original split:")

print(
    pd.crosstab(df["split"], df["class_name"])
)

# Save new dataset
df.to_csv(output_file, index=False)

print("\nNew dataset saved successfully:")
print(output_file)

print("\nOriginal dataset remains unchanged.")
