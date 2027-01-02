import csv
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import joblib

from ml.prepare_marathi_v3 import audit_and_prepare
from ml.train_marathi_v3 import _make_pipeline
from ml.marathi_v3_text import predict_with_threshold


FIELDS = ["id", "text", "label", "category", "script", "template_id", "split"]


class MarathiV3PreparationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "messages.csv"
        self.output = self.root / "processed"
        self.reports = self.root / "reports"

    def write_rows(self, rows, fields=FIELDS):
        with self.source.open("w", encoding="utf-8-sig", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=fields)
            writer.writeheader()
            writer.writerows(rows)

    def prepare(self):
        with (
            patch("ml.prepare_marathi_v3.OUTPUT_DIR", self.output),
            patch("ml.prepare_marathi_v3.REPORT_DIR", self.reports),
            patch(
                "ml.prepare_marathi_v3._audit_existing_datasets",
                return_value={"files_scanned": [], "exact_normalized_overlaps": []},
            ),
        ):
            return audit_and_prepare(self.source)

    def row(self, index, text, label, template, split):
        return {
            "id": str(index),
            "text": text,
            "label": label,
            "category": "promotion" if label == "spam" else "personal",
            "script": "devanagari" if "आई" in text else "roman",
            "template_id": str(template),
            "split": split,
        }

    def test_empty_csv_is_audited_and_writes_empty_partitions(self):
        self.write_rows([])
        result = self.prepare()
        self.assertEqual(result["dataset_audit"]["row_count"], 0)
        self.assertEqual(result["data_summary"]["row_counts"]["cleaned_eligible"], 0)
        self.assertTrue((self.output / "test.csv").is_file())
        self.assertTrue((self.reports / "dataset_audit.json").is_file())

    def test_zero_byte_csv_is_audited_without_inventing_columns(self):
        self.source.write_bytes(b"")
        result = self.prepare()
        self.assertEqual(result["dataset_audit"]["columns"], [])
        self.assertEqual(result["dataset_audit"]["row_count"], 0)
        self.assertFalse(result["data_summary"]["grouping"]["training_ready"])

    def test_missing_values_are_excluded_without_stringifying_nulls(self):
        self.write_rows(
            [
                self.row(1, "", "spam", 1, "train"),
                self.row(2, "आई घरी येईन", "", 2, "test"),
            ]
        )
        result = self.prepare()
        self.assertEqual(result["data_summary"]["row_counts"]["excluded"], 2)
        with (self.output / "excluded_rows.csv").open(
            encoding="utf-8-sig", newline=""
        ) as stream:
            excluded = list(csv.DictReader(stream))
        self.assertEqual(
            {row["exclusion_reason"] for row in excluded},
            {"empty_message", "missing_or_unknown_label"},
        )
        self.assertNotIn("nan", str(excluded).casefold())

    def test_duplicate_text_and_conflicting_labels_are_handled(self):
        self.write_rows(
            [
                self.row(1, "फी भरण्यासाठी आजच या दुव्यावर जा", "spam", 1, "train"),
                self.row(2, " फी   भरण्यासाठी आजच या दुव्यावर जा ", "spam", 1, "train"),
                self.row(3, "पालकांसाठी शाळेत सभा आयोजित केली आहे", "ham", 2, "validation"),
                self.row(4, " पालकांसाठी शाळेत सभा आयोजित केली आहे ", "spam", 3, "validation"),
                self.row(5, "मित्रांसोबत आज बाजारात भेटूया", "ham", 4, "test"),
                self.row(6, "बक्षीस मिळवण्यासाठी शुल्क भरावे लागेल", "spam", 5, "test"),
            ]
        )
        result = self.prepare()
        reasons = result["data_summary"]["exclusion_reason_counts"]
        self.assertEqual(reasons["duplicate_normalized_text"], 1)
        self.assertEqual(reasons["conflicting_labels_for_duplicate_text"], 2)
        self.assertEqual(result["dataset_audit"]["conflicting_label_group_count"], 1)

    def test_template_split_overlap_is_regrouped_without_leakage(self):
        rows = [
            self.row(1, "आई आज संध्याकाळी घरी परत येईल", "ham", 1, "train"),
            self.row(2, "आई उद्या सकाळी घरी परत येईल", "ham", 1, "test"),
        ]
        spam_messages = [
            "शेतकऱ्यांना कर्ज देण्यासाठी आधी फाइल शुल्क पाठवा",
            "शेअर बाजारात आजच रक्कम गुंतवून हमखास नफा मिळवा",
            "लकी ड्रॉमध्ये कार जिंकण्यासाठी लिंक उघडा",
            "वीज जोडणी बंद होण्यापूर्वी अनोळखी ॲप डाउनलोड करा",
            "ऑनलाइन गेम खेळा आणि मोठे बक्षीस मिळवा",
            "नोकरी निश्चित करण्यासाठी वैयक्तिक माहिती पाठवा",
            "तुमचे खाते बंद होईल म्हणून OTP या क्रमांकावर द्या",
        ]
        ham_messages = [
            "उद्या दुपारी कार्यालयात प्रत्यक्ष भेटू",
            "पावसाचा अंदाज पाहून शेतात पाणी द्या",
            "मित्रांसोबत चित्रपट पाहण्यासाठी तिकीट घेतले",
            "शाळेची वार्षिक सभा सोमवारी आयोजित आहे",
            "आईने संध्याकाळी बाजारातून भाजी आणली",
            "तुमची बस सकाळी सात वाजता सुटेल",
            "गॅस सिलिंडरची घरपोच सेवा उद्या मिळेल",
        ]
        for template in range(2, 16):
            label = "spam" if template % 2 == 0 else "ham"
            split = ("train", "validation", "test")[template % 3]
            text = (
                spam_messages[template // 2 - 1]
                if label == "spam"
                else ham_messages[template // 2 - 1]
            )
            rows.append(self.row(template + 1, text, label, template, split))
        self.write_rows(rows)
        result = self.prepare()
        self.assertEqual(
            result["data_summary"]["grouping"]["eligible_groups_crossing_supplied_splits"],
            1,
        )
        self.assertEqual(
            result["data_summary"]["grouping"]["split_strategy"],
            "regenerated_grouped_split_after_supplied_split_audit",
        )
        partitions = {
            name: self._rows(self.output / f"{name}.csv")
            for name in ("train", "validation", "test")
        }
        group_sets = {
            name: {row["split_group"] for row in rows}
            for name, rows in partitions.items()
        }
        self.assertFalse(group_sets["train"] & group_sets["validation"])
        self.assertFalse(group_sets["train"] & group_sets["test"])
        self.assertFalse(group_sets["validation"] & group_sets["test"])

    def test_unicode_and_romanized_text_are_preserved(self):
        devanagari = "आई, मी उद्या पुण्याला येईन।"
        romanized = "Tumhi kal phone kara, mi yeto."
        self.write_rows(
            [
                self.row(1, devanagari, "ham", 1, "train"),
                self.row(2, romanized, "spam", 2, "train"),
                self.row(3, "आज घरी शांतपणे आराम करतो", "ham", 3, "validation"),
                self.row(4, "मोठे बक्षीस मिळवण्यासाठी फी भरा", "spam", 4, "validation"),
                self.row(5, "आईने रात्रीचे जेवण तयार केले", "ham", 5, "test"),
                self.row(6, "नोंदणी करून नोकरीची खात्री मिळवा", "spam", 6, "test"),
            ]
        )
        self.prepare()
        cleaned = self._rows(self.output / "cleaned_messages.csv")
        messages = [row["text"] for row in cleaned]
        self.assertEqual(messages[0], devanagari)
        self.assertEqual(messages[1], romanized)
        self.assertEqual(len(messages), 6)

    @staticmethod
    def _rows(path):
        with path.open(encoding="utf-8-sig", newline="") as stream:
            return list(csv.DictReader(stream))


class MarathiV3ModelTests(unittest.TestCase):
    def test_model_reload_and_prediction(self):
        messages = [
            "सवलत मिळवा आजच पैसे भरा",
            "सवलत मिळवण्यासाठी येथे पैसे पाठवा",
            "मोठे बक्षीस मिळवण्यासाठी शुल्क भरा",
            "आई आज संध्याकाळी घरी येईल",
            "उद्या शाळेत पालकांची बैठक आहे",
            "आज मित्रांसोबत बाजारात भेटू",
        ]
        labels = [1, 1, 1, 0, 0, 0]
        model = _make_pipeline("word_logistic_regression", 1.0)
        model.fit(messages, labels)
        with tempfile.TemporaryDirectory() as temp_dir:
            path = Path(temp_dir) / "candidate.joblib"
            joblib.dump(model, path)
            loaded = joblib.load(path)
        self.assertEqual(
            model.predict(messages).tolist(),
            loaded.predict(messages).tolist(),
        )
        self.assertEqual(
            predict_with_threshold(model, messages, 0.5, "spam_probability"),
            predict_with_threshold(loaded, messages, 0.5, "spam_probability"),
        )


if __name__ == "__main__":
    unittest.main()
