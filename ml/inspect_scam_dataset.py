from datasets import load_dataset
from pathlib import Path
from collections import Counter

# Dataset information
DATASET_NAME = "sidzzz07/scamshield-dataset"

# Local storage path
OUTPUT_DIR = Path("datasets/raw/scamshield")

print("Downloading ScamShield dataset...")

dataset = load_dataset(DATASET_NAME)

print("\nDataset downloaded successfully!")

# Inspect every available split
for split_name, split_data in dataset.items():

    print("\n" + "=" * 50)
    print("SPLIT:", split_name)
    print("=" * 50)

    print("Total records:", len(split_data))
    print("Columns:", split_data.column_names)

    # Language distribution
    print("\nLanguage distribution:")
    print(Counter(split_data["language"]))

    # Label distribution
    print("\nScam label distribution:")
    print(Counter(split_data["is_scam"]))

    # Display sample messages
    print("\nSample records:")

    for i in range(min(3, len(split_data))):
        print("\nMessage:", split_data[i]["text"])
        print("Language:", split_data[i]["language"])
        print("Is scam:", split_data[i]["is_scam"])
        print("Scam intent:", split_data[i]["head2_scam_intent"])

# Save original dataset locally
OUTPUT_DIR.parent.mkdir(parents=True, exist_ok=True)

dataset.save_to_disk(str(OUTPUT_DIR))

print("\nDataset saved successfully at:", OUTPUT_DIR)