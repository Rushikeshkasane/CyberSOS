import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import pandas as pd

from evaluate_independent_multilingual import (
    DEFAULT_SAFE_LABELS,
    DEFAULT_SCAM_LABELS,
    read_and_prepare,
    run_evaluation,
)


COLUMNS = {
    "text": "text",
    "label": "label",
    "language": "language",
    "scenario": "scenario_id",
}
CSV_COLUMNS = ["text", "label", "language", "scenario_id"]


class ReadAndPrepareTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp_dir.cleanup)
        self.input_path = Path(self.temp_dir.name) / "messages.csv"

    def write_csv(self, rows):
        pd.DataFrame(rows, columns=CSV_COLUMNS).to_csv(
            self.input_path, index=False, encoding="utf-8"
        )

    def read(self):
        return read_and_prepare(
            self.input_path,
            DEFAULT_SAFE_LABELS,
            DEFAULT_SCAM_LABELS,
            COLUMNS,
        )

    def test_header_only_csv_stops_without_metrics(self):
        self.write_csv([])
        frame, eligible, excluded, audit = self.read()

        self.assertTrue(frame.empty)
        self.assertTrue(eligible.empty)
        self.assertTrue(excluded.empty)
        self.assertEqual(audit["same_label_duplicate_rows_excluded"], 0)

        output_dir = Path(self.temp_dir.name) / "reports"
        with patch(
            "evaluate_independent_multilingual.audit_training_overlap",
            return_value={},
        ):
            with self.assertRaisesRegex(ValueError, "No eligible messages"):
                run_evaluation(
                    self.input_path,
                    output_dir,
                    DEFAULT_SAFE_LABELS,
                    DEFAULT_SCAM_LABELS,
                    COLUMNS,
                )

        self.assertTrue((output_dir / "dataset_audit.json").is_file())
        self.assertFalse((output_dir / "evaluation_report.json").exists())

    def test_valid_csv_without_duplicates_is_eligible(self):
        self.write_csv(
            [
                {
                    "text": "Please review your account statement.",
                    "label": "safe",
                    "language": "English",
                    "scenario_id": "safe-1",
                },
                {
                    "text": "Send your account code to claim a payment.",
                    "label": "scam",
                    "language": "Hindi",
                    "scenario_id": "scam-1",
                },
            ]
        )
        _, eligible, excluded, audit = self.read()

        self.assertEqual(len(eligible), 2)
        self.assertTrue(excluded.empty)
        self.assertEqual(audit["duplicate_normalized_text_groups"], 0)
        self.assertEqual(audit["same_label_duplicate_rows_excluded"], 0)
        self.assertEqual(eligible["target"].tolist(), [0, 1])

    def test_missing_values_remain_empty_strings_and_are_excluded(self):
        self.write_csv(
            [
                {
                    "text": None,
                    "label": None,
                    "language": None,
                    "scenario_id": None,
                }
            ]
        )
        frame, eligible, excluded, audit = self.read()

        self.assertTrue(eligible.empty)
        self.assertEqual(len(excluded), 1)
        self.assertEqual(frame.loc[0, "text"], "")
        self.assertEqual(frame.loc[0, "label_raw"], "")
        self.assertEqual(frame.loc[0, "language"], "")
        self.assertEqual(frame.loc[0, "scenario_id"], "")
        self.assertNotIn("nan", str(frame.loc[0, "_text_key"]).casefold())
        self.assertNotIn("nan", str(frame.loc[0, "_label_key"]).casefold())
        self.assertEqual(
            audit["required_missing_or_empty_values"],
            {"text": 1, "label": 1, "language": 1},
        )

    def test_same_label_duplicate_is_excluded_after_first_occurrence(self):
        self.write_csv(
            [
                {
                    "text": "Pay now",
                    "label": "scam",
                    "language": "English",
                    "scenario_id": "scenario-1",
                },
                {
                    "text": "  PAY   NOW ",
                    "label": "scam",
                    "language": "English",
                    "scenario_id": "scenario-1",
                },
            ]
        )
        _, eligible, excluded, audit = self.read()

        self.assertEqual(len(eligible), 1)
        self.assertEqual(len(excluded), 1)
        self.assertIn("duplicate_same_label_text", excluded.iloc[0]["exclusion_reason"])
        self.assertEqual(audit["duplicate_normalized_text_groups"], 1)
        self.assertEqual(audit["same_label_duplicate_rows_excluded"], 1)

    def test_conflicting_labels_still_exclude_all_matching_text(self):
        self.write_csv(
            [
                {
                    "text": "Review this account",
                    "label": "safe",
                    "language": "English",
                    "scenario_id": "scenario-1",
                },
                {
                    "text": " REVIEW   THIS ACCOUNT ",
                    "label": "scam",
                    "language": "English",
                    "scenario_id": "scenario-1",
                },
            ]
        )
        _, eligible, excluded, audit = self.read()

        self.assertTrue(eligible.empty)
        self.assertEqual(len(excluded), 2)
        self.assertTrue(
            excluded["exclusion_reason"]
            .str.contains("conflicting_labels_for_normalized_text", na=False)
            .all()
        )
        self.assertEqual(audit["conflicting_normalized_text_groups"], 1)
        self.assertEqual(audit["same_label_duplicate_rows_excluded"], 0)


if __name__ == "__main__":
    unittest.main()
