import pandas as pd
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent

OUTPUT_DIR = (
    BASE_DIR / "datasets" / "marathi" / "raw"
)

OUTPUT_DIR.mkdir(parents=True, exist_ok=True)

OUTPUT_FILE = OUTPUT_DIR / "marathi_indian_dataset.csv"

columns = [
    "message",
    "label",
    "language",
    "script",
    "scam_category",
    "data_source",
    "verification_status"
]

df = pd.DataFrame(columns=columns)

df.to_csv(
    OUTPUT_FILE,
    index=False,
    encoding="utf-8-sig"
)

print("Marathi dataset template created!")
print("Columns:", columns)
print("Saved to:", OUTPUT_FILE)