import unittest
from unittest.mock import patch

from backend.app import app


class FakePortablePredictor:
    def __init__(self, label, spam_score, matched_features):
        self.result = {
            "label": label,
            "spam_score": spam_score,
            "matched_features": matched_features,
            "model": "test-sms-model",
        }

    def predict(self, message):
        return dict(self.result)


class AnalyzeApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()

    def test_spam_prediction_with_rule_indicators_returns_high_risk(self):
        with patch(
            "backend.app.sms_predictor",
            FakePortablePredictor("spam", 0.95, 4),
        ):
            response = self.client.post(
                "/analyze",
                json={"message": "Urgent, claim your prize now"},
            )

        self.assertEqual(response.status_code, 200)
        result = response.get_json()
        self.assertEqual(result["analysis_source"], "hybrid")
        self.assertEqual(result["risk_level"], "HIGH")
        self.assertEqual(result["received_text"], "Urgent, claim your prize now")
        self.assertIn("recommended_action", result)

    def test_ham_prediction_is_low_but_not_marked_safe(self):
        with patch(
            "backend.app.sms_predictor",
            FakePortablePredictor("ham", 0.04, 4),
        ):
            response = self.client.post(
                "/analyze",
                json={"message": "I will call you tomorrow"},
            )

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(result["risk_level"], "LOW")
        self.assertEqual(result["analysis_source"], "ml")
        self.assertTrue(
            any("not safety probabilities" in reason for reason in result["reasons"])
        )

    def test_invalid_json_empty_and_non_string_message_are_rejected(self):
        invalid_json = self.client.post(
            "/analyze",
            data="not json",
            content_type="application/json",
        )
        empty_message = self.client.post("/analyze", json={"message": "  "})
        non_string = self.client.post("/analyze", json={"message": 42})

        self.assertEqual(invalid_json.status_code, 400)
        self.assertEqual(empty_message.status_code, 400)
        self.assertEqual(non_string.status_code, 400)

    def test_hybrid_contract_and_primary_result(self):
        with patch(
            "backend.app.generate_prediction",
            return_value={
                "predicted_class": 2,
                "predicted_category": "Scam / Fraud",
                "model_scores": {
                    "Legitimate": 2.0,
                    "General Spam": 8.0,
                    "Scam / Fraud": 90.0,
                },
            },
        ), patch(
            "backend.app.sms_predictor",
            FakePortablePredictor("ham", 0.02, 2),
        ):
            response = self.client.post(
                "/api/analyze-hybrid",
                json={"message": "Urgent: verify account and share OTP"},
            )

        self.assertEqual(response.status_code, 200)
        result = response.get_json()
        self.assertEqual(result["status"], "success")
        self.assertEqual(result["prediction"], "Scam / Fraud")
        self.assertEqual(result["risk_level"], "HIGH")
        self.assertEqual(result["classification_type"], "three_class_scam_detection")
        self.assertEqual(result["secondary_status"], "available")
        self.assertIn("model_scores", result)

    def test_hybrid_secondary_unavailable_is_non_fatal(self):
        with patch(
            "backend.app.generate_prediction",
            return_value={
                "predicted_class": 0,
                "predicted_category": "Legitimate",
                "model_scores": {
                    "Legitimate": 97.0,
                    "General Spam": 2.0,
                    "Scam / Fraud": 1.0,
                },
            },
        ), patch(
            "backend.app.sms_predictor.predict",
            side_effect=RuntimeError("secondary unavailable"),
        ):
            response = self.client.post(
                "/api/analyze-hybrid",
                json={"message": "We are meeting for lunch tomorrow"},
            )

        self.assertEqual(response.status_code, 200)
        result = response.get_json()
        self.assertEqual(result["prediction"], "Legitimate")
        self.assertEqual(result["secondary_status"], "unavailable")
        self.assertIsNone(result["secondary_prediction"])
        self.assertTrue(
            any("Secondary SMS model unavailable" in reason for reason in result["reasons"])
        )

    def test_hybrid_primary_failure_returns_503(self):
        with patch(
            "backend.app.generate_prediction",
            side_effect=RuntimeError("primary unavailable"),
        ):
            response = self.client.post(
                "/api/analyze-hybrid",
                json={"message": "Please verify your account"},
            )

        self.assertEqual(response.status_code, 503)
        result = response.get_json()
        self.assertEqual(result["error"], "primary_model_unavailable")


if __name__ == "__main__":
    unittest.main()
