
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

from backend.app import SMS_MODEL_PATH, app
from backend.portable_predictor import PortablePredictor


class FakePortablePredictor:
    """Fake predictor used to test API responses independently."""

    def __init__(self, label, spam_score, matched_features):
        self.result = {
            "label": label,
            "spam_score": spam_score,
            "matched_features": matched_features,
            "model": "test-sms-model",
        }

    def predict(self, message):
        return dict(self.result)


class PortablePredictorTests(unittest.TestCase):

    def setUp(self):
        self.predictor = PortablePredictor(SMS_MODEL_PATH)

    def test_portable_model_returns_structured_prediction(self):
        result = self.predictor.predict(
            "Urgent, claim your prize now"
        )

        self.assertIn(result["label"], {"ham", "spam"})
        self.assertGreaterEqual(result["spam_score"], 0.0)
        self.assertLessEqual(result["spam_score"], 1.0)

        self.assertAlmostEqual(
            result["spam_score"] + result["ham_score"],
            1.0,
            places=5,
        )

        self.assertIsInstance(
            result["matched_features"],
            int,
        )

        self.assertEqual(
            result["model"],
            "sms-char-tfidf-v1",
        )

    def test_non_string_input_is_rejected(self):
        with self.assertRaises(ValueError):
            self.predictor.predict(42)

    def test_missing_model_file_is_reported(self):
        with TemporaryDirectory() as directory:

            missing_path = (
                Path(directory) / "missing-model.json"
            )

            with self.assertRaises(FileNotFoundError):
                PortablePredictor(missing_path)


class MessageAnalysisApiTests(unittest.TestCase):

    def setUp(self):
        self.client = app.test_client()

    def test_android_message_route_returns_portable_prediction(self):
        message = "Urgent, claim your prize now"

        response = self.client.post(
            "/analyze",
            json={"message": message},
        )

        self.assertEqual(response.status_code, 200)

        result = response.get_json()

        self.assertEqual(
            result["analysis_status"],
            "Portable SMS ML prediction (experimental)",
        )

        self.assertEqual(
            result["analysis_source"],
            "hybrid",
        )

        self.assertIn(
            result["risk_level"],
            {"HIGH", "MEDIUM", "LOW"},
        )

        self.assertEqual(
            result["received_text"],
            message,
        )

        self.assertTrue(
            result["recommended_action"]
        )

        self.assertEqual(
            result["model"],
            "sms-char-tfidf-v1",
        )

    def test_spam_prediction_with_rule_indicators_returns_high_risk(self):

        with patch(
            "backend.app.sms_predictor",
            FakePortablePredictor(
                "spam",
                0.95,
                4,
            ),
        ):

            response = self.client.post(
                "/analyze",
                json={
                    "message": "Urgent, claim your prize now"
                },
            )

        self.assertEqual(response.status_code, 200)

        result = response.get_json()

        self.assertEqual(
            result["analysis_source"],
            "hybrid",
        )

        self.assertEqual(
            result["risk_level"],
            "HIGH",
        )

        self.assertEqual(
            result["received_text"],
            "Urgent, claim your prize now",
        )

        self.assertIn(
            "recommended_action",
            result,
        )

    def test_ham_prediction_is_low_but_not_marked_safe(self):

        with patch(
            "backend.app.sms_predictor",
            FakePortablePredictor(
                "ham",
                0.04,
                4,
            ),
        ):

            response = self.client.post(
                "/analyze",
                json={
                    "message": "I will call you tomorrow"
                },
            )

        self.assertEqual(response.status_code, 200)

        result = response.get_json()

        self.assertEqual(
            result["risk_level"],
            "LOW",
        )

        self.assertEqual(
            result["analysis_source"],
            "ml",
        )

        self.assertTrue(
            any(
                "not safety probabilities" in reason
                for reason in result["reasons"]
            )
        )

    def test_sms_prediction_returns_structured_response(self):

        message = "Urgent, claim your prize now"

        response = self.client.post(
            "/analyze",
            json={"message": message},
        )

        self.assertEqual(response.status_code, 200)

        result = response.get_json()

        self.assertIn(
            result["risk_level"],
            {"HIGH", "MEDIUM", "LOW"},
        )

        self.assertIn(
            result["analysis_source"],
            {"hybrid", "ml", "rules"},
        )

        self.assertIn(
            "recommended_action",
            result,
        )

        self.assertEqual(
            result["received_text"],
            message,
        )

    def test_portable_sms_route_returns_model_result(self):

        response = self.client.post(
            "/api/predict-sms",
            json={
                "message": "I will call you tomorrow"
            },
        )

        self.assertEqual(response.status_code, 200)

        result = response.get_json()

        self.assertEqual(
            result["status"],
            "success",
        )

        self.assertIn(
            result["label"],
            {"ham", "spam"},
        )

        self.assertEqual(
            result["model"],
            "sms-char-tfidf-v1",
        )

        self.assertTrue(result["warning"])

    def test_ham_prediction_does_not_claim_guaranteed_safety(self):

        response = self.client.post(
            "/api/predict-sms",
            json={
                "message": "I will call you tomorrow"
            },
        )

        self.assertEqual(response.status_code, 200)

        result = response.get_json()

        self.assertTrue(result["warning"])

        self.assertIn(
            "does not guarantee safety",
            result["warning"],
        )

    def test_rule_indicators_are_returned(self):

        response = self.client.post(
            "/analyze",
            json={
                "message": (
                    "Send your OTP now and claim your prize"
                )
            },
        )

        self.assertEqual(response.status_code, 200)

        result = response.get_json()

        self.assertIn(
            "SMS model prediction:",
            result["reasons"][0],
        )

        self.assertGreaterEqual(
            len(result["reasons"]),
            2,
        )

    def test_invalid_json_empty_and_non_string_message_are_rejected(self):

        invalid_json = self.client.post(
            "/analyze",
            data="not json",
            content_type="application/json",
        )

        empty_message = self.client.post(
            "/analyze",
            json={"message": "  "},
        )

        non_string = self.client.post(
            "/analyze",
            json={"message": 42},
        )

        self.assertEqual(
            invalid_json.status_code,
            400,
        )

        self.assertEqual(
            empty_message.status_code,
            400,
        )

        self.assertEqual(
            non_string.status_code,
            400,
        )

    def test_home_route_still_works(self):

        response = self.client.get("/")

        self.assertEqual(
            response.status_code,
            200,
        )

    def test_request_id_is_echoed_and_logged_without_request_body(self):
        request_id = "86f7301a-5493-4891-b6f4-bdb5b87d390a"

        with self.assertLogs(app.logger, level="INFO") as captured:
            response = self.client.get(
                "/api/health",
                headers={"X-Request-ID": request_id},
            )

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.headers.get("X-Request-ID"), request_id)
        self.assertTrue(any(
            f"request_id={request_id}" in line
            and "path=/api/health" in line
            and "status=200" in line
            for line in captured.output
        ))


if __name__ == "__main__":
    unittest.main()
