import tempfile
import unittest
from pathlib import Path

import joblib
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import Pipeline

from ml.marathi_v3_text import NFCNormalizer, predict_with_threshold
from ml.train_marathi_v3_1 import (
    DATA_DIR,
    _historic_v3_false_positive_analysis,
    _score_predictions,
    _select_threshold,
    _validate_group_splits,
    _read_rows,
)


class MarathiV31EvaluationTests(unittest.TestCase):
    def test_existing_partitions_have_no_template_or_group_leakage(self):
        splits = {
            name: _read_rows(DATA_DIR / f"{name}.csv")
            for name in ("train", "validation", "test")
        }
        audit = _validate_group_splits(splits)
        self.assertTrue(
            all(not overlap for overlap in audit["group_overlap"].values())
        )
        self.assertTrue(
            all(not overlap for overlap in audit["template_id_overlap"].values())
        )

    def test_validation_threshold_selection_prioritizes_95_percent_recall(self):
        actual = [0, 0, 1, 1]
        probabilities = [0.10, 0.52, 0.61, 0.91]
        selected, comparisons = _select_threshold(actual, probabilities)
        self.assertEqual(len(comparisons), 10)
        self.assertGreaterEqual(selected["spam_recall"], 0.95)
        self.assertEqual(selected["threshold"], 0.60)

    def test_rates_and_confusion_metrics_are_reported(self):
        metrics = _score_predictions([0, 0, 1, 1], [0, 1, 1, 0])
        self.assertEqual(metrics["false_positives"], 1)
        self.assertEqual(metrics["false_negatives"], 1)
        self.assertEqual(metrics["false_positive_rate"], 0.5)
        self.assertEqual(metrics["false_negative_rate"], 0.5)
        self.assertEqual(metrics["confusion_matrix"]["matrix"], [[1, 1], [1, 1]])

    def test_undefined_rates_are_not_reported_as_zero(self):
        ham_only = _score_predictions([0, 0], [0, 1])
        spam_only = _score_predictions([1, 1], [1, 0])
        self.assertIsNone(ham_only["false_negative_rate"])
        self.assertIsNone(spam_only["false_positive_rate"])

    def test_historic_false_positive_analysis_groups_inspected_errors(self):
        result = _historic_v3_false_positive_analysis()
        self.assertEqual(result["false_positive_count"], 41)
        self.assertEqual(
            {key: value["count"] for key, value in result["grouped_by_category"].items()},
            {"bank_alert": 30, "school_work": 8, "service": 3},
        )
        self.assertEqual(result["grouped_by_script"], {"devanagari": 41})

    def test_model_reload_threshold_prediction_and_devanagari(self):
        messages = [
            "मोठे बक्षीस मिळवण्यासाठी शुल्क भरा",
            "लॉटरी जिंकण्यासाठी आजच रक्कम पाठवा",
            "घरबसल्या कामासाठी नोंदणी फी भरा",
            "आई आज संध्याकाळी घरी परत येईल",
            "उद्या शाळेत पालकांची बैठक आहे",
            "मित्रांसोबत बाजारात भेटूया",
        ]
        labels = [1, 1, 1, 0, 0, 0]
        pipeline = Pipeline(
            [
                ("unicode_nfc", NFCNormalizer()),
                (
                    "tfidf",
                    TfidfVectorizer(
                        analyzer="char",
                        ngram_range=(2, 5),
                        min_df=1,
                    ),
                ),
                ("classifier", LogisticRegression(alpha=1.0, max_iter=500)),
            ]
        )
        pipeline.fit(messages, labels)
        self.assertTrue(pipeline.predict(["आई, मी उद्या पुण्याला येईन।"]).size == 1)
        with tempfile.TemporaryDirectory() as temp_dir:
            path = Path(temp_dir) / "candidate.joblib"
            joblib.dump(pipeline, path)
            loaded = joblib.load(path)
        self.assertEqual(
            predict_with_threshold(pipeline, messages, 0.5, "spam_probability"),
            predict_with_threshold(loaded, messages, 0.5, "spam_probability"),
        )


if __name__ == "__main__":
    unittest.main()
