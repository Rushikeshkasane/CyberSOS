
from pathlib import Path
import pandas as pd
import re

backend = Path(__file__).resolve().parent.parent

input_file = backend / "datasets" / "processed" / "messages.csv"
output_file = backend / "datasets" / "processed" / "cleaned_messages.csv"

df = pd.read_csv(input_file)

# Remove missing messages and labels
df = df.dropna(subset=["message", "label"]).copy()

# Convert messages to text
df["message"] = df["message"].astype(str)

# Clean SMS messages
def clean_text(message):
    message = message.lower()
    message = re.sub(r"http\S+|www\S+", " URL ", message)
    message = re.sub(r"[^a-zA-Z0-9\s]", " ", message)
    message = re.sub(r"\s+", " ", message)
    return message.strip()

df["cleaned_message"] = df["message"].apply(clean_text)

# Remove messages that become empty after cleaning
df = df[df["cleaned_message"] != ""]

# Save cleaned dataset
df.to_csv(output_file, index=False)

print("Preprocessing completed!")
print("Total messages:", len(df))
print("Missing values:", df["cleaned_message"].isna().sum())
print("Saved:", output_file)
