
import pandas as pd

FILE = "datasets/processed/combined_scam_dataset.csv"

df = pd.read_csv(FILE)

# Find groups appearing in multiple splits
overlapping = (
    df.groupby("split_group")["split"]
    .nunique()
)

overlapping_groups = overlapping[overlapping > 1].index

print("Overlapping group IDs:")
print(list(overlapping_groups))

print("\nDetailed group report:")

for group_id in overlapping_groups:

    group_df = df[df["split_group"] == group_id]

    print("\n" + "=" * 70)
    print("GROUP:", group_id)
    print("=" * 70)

    print("Total records:", len(group_df))
    print("\nSplit distribution:")
    print(group_df["split"].value_counts())

    print("\nLanguage distribution:")
    print(group_df["language"].value_counts())

    print("\nLabel distribution:")
    print(group_df["label"].value_counts())

    print("\nSample messages:")

    for _, row in group_df.head(5).iterrows():
        print(f"\nSplit: {row['split']}")
        print(f"Label: {row['label']}")
        print(f"Message: {row['message']}")
