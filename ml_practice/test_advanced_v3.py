"""Focused integrity and model-reload tests for the advanced v3 experiment."""

from __future__ import annotations

import csv
import re
import unittest
from collections import Counter
from pathlib import Path

import joblib

from ml.marathi_v3_text import NFCNormalizer
from ml_practice.train_advanced_v3 import (
    DATASET_PATH,
    MANIFEST_PATH,
    MODEL_PATH,
    REGRESSION_PATH,
)


def _read(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8-sig", newline="") as stream:
        return list(csv.DictReader(stream))


class AdvancedV3DatasetTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.rows = _read(DATASET_PATH)
        cls.regression_rows = _read(REGRESSION_PATH)

    def test_dataset_is_balanced_and_uses_all_three_partitions(self):
        self.assertEqual(len(self.rows), 1944)
        self.assertEqual(
            Counter(row["label"] for row in self.rows),
            {"spam": 972, "ham": 972},
        )
        self.assertEqual(
            Counter(row["split"] for row in self.rows),
            {"train": 1296, "validation": 324, "test": 324},
        )

    def test_template_families_do_not_cross_partitions(self):
        groups = {
            split: {
                row["group_id"] for row in self.rows if row["split"] == split
            }
            for split in ("train", "validation", "test")
        }
        templates = {
            split: {
                row["template_id"] for row in self.rows if row["split"] == split
            }
            for split in ("train", "validation", "test")
        }
        for left, right in (
            ("train", "validation"),
            ("train", "test"),
            ("validation", "test"),
        ):
            self.assertFalse(groups[left] & groups[right])
            self.assertFalse(templates[left] & templates[right])

    def test_script_mix_is_balanced_in_each_partition(self):
        for split in ("train", "validation", "test"):
            split_rows = [row for row in self.rows if row["split"] == split]
            counts = Counter(
                row["script"] for row in split_rows
            )
            self.assertEqual(set(counts), {"devanagari", "mixed", "roman"})
            for label in ("ham", "spam"):
                label_scripts = {
                    row["script"] for row in split_rows if row["label"] == label
                }
                self.assertEqual(label_scripts, {"devanagari", "mixed", "roman"})
            for row in split_rows:
                without_placeholders = re.sub(
                    r"<(?:OTP|URL|PHONE)>",
                    "",
                    row["text"],
                    flags=re.IGNORECASE,
                )
                has_devanagari = any(
                    "\u0900" <= character <= "\u097f"
                    for character in row["text"]
                )
                has_latin = re.search(r"[A-Za-z]", without_placeholders) is not None
                expected_script = (
                    "mixed"
                    if has_devanagari and has_latin
                    else "devanagari"
                    if has_devanagari
                    else "roman"
                )
                self.assertEqual(row["script"], expected_script, row["text"])

    def test_manual_regression_set_is_separate_and_has_30_cases(self):
        self.assertEqual(len(self.regression_rows), 30)
        dataset_texts = {row["text"].casefold() for row in self.rows}
        regression_texts = {
            row["text"].casefold() for row in self.regression_rows
        }
        self.assertFalse(dataset_texts & regression_texts)

    def test_unicode_normalizer_preserves_marathi_in_nfc(self):
        normalizer = NFCNormalizer()
        decomposed = "क\u093e"
        normalized = "का"
        self.assertEqual(normalizer.fit_transform([decomposed]), [normalized])


class AdvancedV3PipelineTests(unittest.TestCase):
    def test_candidate_artifacts_exist_and_reload(self):
        self.assertTrue(MODEL_PATH.is_file())
        self.assertTrue(MANIFEST_PATH.is_file())
        pipeline = joblib.load(MODEL_PATH)
        self.assertEqual({str(label) for label in pipeline.classes_}, {"ham", "spam"})
        predictions = pipeline.predict(
            [
                "तुमचा OTP <OTP> आहे. कोणालाही सांगू नका.",
                "Aai, mi sandhyakali ghari yenar aahe.",
            ]
        )
        self.assertEqual(len(predictions), 2)
        self.assertTrue(set(map(str, predictions)).issubset({"ham", "spam"}))


if __name__ == "__main__":
    unittest.main()
