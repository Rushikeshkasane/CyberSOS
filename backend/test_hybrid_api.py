import unittest
from unittest.mock import patch

from backend.app import app


REQUEST_ID = "86f7301a-5493-4891-b6f4-bdb5b87d390a"
REQUIRED_FIELDS = {
    "status",
    "analysis_status",
    "analysis_source",
    "message",
    "risk_level",
    "prediction",
    "classification_type",
    "model_name",
    "model_scores",
    "secondary_prediction",
    "secondary_spam_score",
    "secondary_model",
    "secondary_status",
    "reasons",
    "recommended_action",
    "received_text",
}


class FakePortablePredictor:
    def __init__(self, label="ham", spam_score=0.1, matched_features=3):
        self.label = label
        self.spam_score = spam_score
        self.matched_features = matched_features

    def predict(self, _message):
        return {
            "label": self.label,
            "spam_score": self.spam_score,
            "matched_features": self.matched_features,
            "model": "test-sms-model",
        }


class HybridAnalysisApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()

    def post_hybrid(self, message, primary_category, primary_scores=None):
        primary_result = {
            "predicted_class": {
                "Legitimate": 0,
                "General Spam": 1,
                "Scam / Fraud": 2,
            }[primary_category],
            "predicted_category": primary_category,
            "model_scores": primary_scores or {
                "Legitimate": 90.0,
                "General Spam": 5.0,
                "Scam / Fraud": 5.0,
            },
        }
        with patch(
            "backend.app.generate_prediction",
            return_value=primary_result,
        ), patch(
            "backend.app.sms_predictor",
            FakePortablePredictor(),
        ):
            return self.client.post(
                "/api/analyze-hybrid",
                json={"message": message},
            )

    def test_legitimate_message_returns_low_and_required_contract(self):
        response = self.post_hybrid(
            "Your appointment is confirmed for tomorrow.",
            "Legitimate",
        )

        self.assertEqual(response.status_code, 200)
        result = response.get_json()
        self.assertEqual(result["prediction"], "Legitimate")
        self.assertEqual(result["risk_level"], "LOW")
        self.assertTrue(REQUIRED_FIELDS.issubset(result))
        self.assertIn(result["risk_level"], {"HIGH", "MEDIUM", "LOW"})

    def test_general_spam_returns_medium(self):
        response = self.post_hybrid(
            "A generic promotional message.",
            "General Spam",
            {
                "Legitimate": 10.0,
                "General Spam": 85.0,
                "Scam / Fraud": 5.0,
            },
        )

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.get_json()["risk_level"], "MEDIUM")

    def test_scam_fraud_returns_high(self):
        response = self.post_hybrid(
            "A verified scam example.",
            "Scam / Fraud",
            {
                "Legitimate": 2.0,
                "General Spam": 8.0,
                "Scam / Fraud": 90.0,
            },
        )

        self.assertEqual(response.status_code, 200)
        result = response.get_json()
        self.assertEqual(result["prediction"], "Scam / Fraud")
        self.assertEqual(result["risk_level"], "HIGH")

    def test_empty_invalid_json_and_oversized_messages_are_rejected(self):
        empty = self.client.post(
            "/api/analyze-hybrid",
            json={"message": "  "},
        )
        invalid_json = self.client.post(
            "/api/analyze-hybrid",
            data="not json",
            content_type="application/json",
        )
        oversized = self.client.post(
            "/api/analyze-hybrid",
            json={"message": "x" * 5001},
        )

        self.assertEqual(empty.status_code, 400)
        self.assertEqual(invalid_json.status_code, 400)
        self.assertEqual(oversized.status_code, 400)

    def test_primary_failure_returns_503(self):
        with patch(
            "backend.app.generate_prediction",
            side_effect=RuntimeError("model unavailable"),
        ):
            response = self.client.post(
                "/api/analyze-hybrid",
                json={"message": "ordinary message"},
            )

        self.assertEqual(response.status_code, 503)
        self.assertEqual(
            response.get_json()["error"],
            "primary_model_unavailable",
        )

    def test_secondary_failure_keeps_primary_and_reports_unavailable(self):
        primary_result = {
            "predicted_class": 0,
            "predicted_category": "Legitimate",
            "model_scores": {
                "Legitimate": 90.0,
                "General Spam": 5.0,
                "Scam / Fraud": 5.0,
            },
        }
        with patch(
            "backend.app.generate_prediction",
            return_value=primary_result,
        ), patch(
            "backend.app.sms_predictor.predict",
            side_effect=RuntimeError("secondary unavailable"),
        ):
            response = self.client.post(
                "/api/analyze-hybrid",
                json={"message": "An ordinary message."},
            )

        self.assertEqual(response.status_code, 200)
        result = response.get_json()
        self.assertEqual(result["risk_level"], "LOW")
        self.assertEqual(result["secondary_status"], "unavailable")
        self.assertIsNone(result["secondary_prediction"])
        self.assertIsNone(result["secondary_spam_score"])
        self.assertIsNone(result["secondary_model"])

    def test_request_id_is_echoed_and_response_contract_is_valid(self):
        with patch(
            "backend.app.generate_prediction",
            return_value={
                "predicted_class": 0,
                "predicted_category": "Legitimate",
                "model_scores": {
                    "Legitimate": 90.0,
                    "General Spam": 5.0,
                    "Scam / Fraud": 5.0,
                },
            },
        ), patch(
            "backend.app.sms_predictor",
            FakePortablePredictor(),
        ):
            response = self.client.post(
                "/api/analyze-hybrid",
                json={"message": "An ordinary message."},
                headers={"X-Request-ID": REQUEST_ID},
            )

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.headers.get("X-Request-ID"), REQUEST_ID)
        result = response.get_json()
        self.assertTrue(REQUIRED_FIELDS.issubset(result))
        self.assertIn(result["risk_level"], {"HIGH", "MEDIUM", "LOW"})
        self.assertEqual(result["status"], "success")


if __name__ == "__main__":
    unittest.main()
