
from pathlib import Path
import pandas as pd

# Get backend folder path
backend = Path(__file__).resolve().parent.parent

# Dataset paths
raw_file = backend / "datasets" / "raw" / "SMSSpamCollection"
output_file = backend / "datasets" / "processed" / "messages.csv"

# Read original dataset
df = pd.read_csv(
    raw_file,
    sep="\t",
    header=None,
    names=["label", "message"]
)

# Clean dataset
df["message"] = df["message"].str.strip()
df = df.dropna(subset=["label", "message"])
df = df[df["message"] != ""]
df = df.drop_duplicates(subset=["label", "message"])

# Convert labels into numbers
df["label"] = df["label"].map({
    "ham": 0,
    "spam": 1
})

if df["label"].isna().any():
    raise ValueError("Unexpected label found!")

# Save cleaned dataset
df = df[["message", "label"]]
output_file.parent.mkdir(parents=True, exist_ok=True)
df.to_csv(output_file, index=False)

print("Dataset prepared successfully!")
print("Total messages:", len(df))
print(df["label"].value_counts())
