import pandas as pd
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent

INPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_manual_review_sample.csv"
)

OUTPUT_FILE = (
    BASE_DIR / "datasets" / "marathi" /
    "processed" / "marathi_manual_review.xlsx"
)

df = pd.read_csv(INPUT_FILE)

df.insert(
    0,
    "review_id",
    range(1, len(df) + 1)
)

df["translation_quality"] = ""
df["meaning_preserved"] = ""
df["reviewer_notes"] = ""

with pd.ExcelWriter(OUTPUT_FILE, engine="openpyxl") as writer:
    df.to_excel(
        writer,
        sheet_name="Marathi Review",
        index=False
    )

    worksheet = writer.sheets["Marathi Review"]

    worksheet.freeze_panes = "A2"
    worksheet.auto_filter.ref = worksheet.dimensions

    widths = {
        "A": 12,
        "B": 65,
        "C": 65,
        "D": 18,
        "E": 12,
        "F": 18,
        "G": 15,
        "H": 22,
        "I": 50
    }

    for column, width in widths.items():
        worksheet.column_dimensions[column].width = width

print("Excel review file created!")
print("Total records:", len(df))
print("Saved to:", OUTPUT_FILE)