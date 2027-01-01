import unittest
<<<<<<< HEAD

from backend.app import app
=======
from pathlib import Path
from unittest.mock import patch

from backend.app import _load_model, app


class FakeModel:
    classes_ = (0, 1)

    def predict(self, messages):
        return [1 if "prize" in message.lower() else 0 for message in messages]

    def predict_proba(self, messages):
        return [
            [0.08, 0.92] if "prize" in message.lower() else [0.96, 0.04]
            for message in messages
        ]
>>>>>>> 41e081489f9316eaa045ba44d10b224b507a29d7


class AnalyzeApiTests(unittest.TestCase):
    def setUp(self):
<<<<<<< HEAD
        self.client = app.test_client()

    def test_sms_prediction_returns_structured_response(self):
=======
        self.original_model = app.extensions.get("sms_model")
        self.client = app.test_client()

    def tearDown(self):
        app.extensions["sms_model"] = self.original_model

    def test_ml_spam_prediction_returns_structured_high_risk(self):
        app.extensions["sms_model"] = FakeModel()

>>>>>>> 41e081489f9316eaa045ba44d10b224b507a29d7
        response = self.client.post(
            "/analyze",
            json={"message": "Urgent, claim your prize now"},
        )

        self.assertEqual(response.status_code, 200)
        result = response.get_json()
<<<<<<< HEAD
        self.assertIn(result["risk_level"], {"HIGH", "MEDIUM", "LOW"})
        self.assertEqual(result["analysis_source"] in {"hybrid", "ml", "rules"}, True)
        self.assertIn("recommended_action", result)
        self.assertEqual(result["received_text"], "Urgent, claim your prize now")

    def test_ham_prediction_does_not_claim_guaranteed_safety(self):
=======
        self.assertEqual(result["analysis_status"], "ML prediction with rule indicators")
        self.assertEqual(result["analysis_source"], "hybrid")
        self.assertEqual(result["risk_level"], "HIGH")
        self.assertEqual(result["received_text"], "Urgent, claim your prize now")
        self.assertIn("recommended_action", result)

    def test_ml_ham_prediction_is_low_but_not_marked_safe(self):
        app.extensions["sms_model"] = FakeModel()

>>>>>>> 41e081489f9316eaa045ba44d10b224b507a29d7
        response = self.client.post(
            "/analyze",
            json={"message": "I will call you tomorrow"},
        )

        result = response.get_json()
<<<<<<< HEAD
        self.assertEqual(response.status_code, 200)
        self.assertIn("safety", result["message"].lower())

    def test_rule_indicators_are_returned(self):
=======
        self.assertEqual(result["risk_level"], "LOW")
        self.assertEqual(result["analysis_source"], "ml")
        self.assertIn("not a guarantee of safety", result["message"])

    def test_missing_model_uses_labeled_rule_fallback(self):
        app.extensions["sms_model"] = None

>>>>>>> 41e081489f9316eaa045ba44d10b224b507a29d7
        response = self.client.post(
            "/analyze",
            json={"message": "Send your OTP now and claim your prize"},
        )

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
<<<<<<< HEAD
        self.assertIn("SMS model prediction:", result["reasons"][0])
        self.assertGreaterEqual(len(result["reasons"]), 2)
=======
        self.assertEqual(
            result["analysis_status"],
            "Rule-based fallback (English indicators only)",
        )
        self.assertEqual(result["analysis_source"], "rules")
        self.assertEqual(result["risk_level"], "HIGH")
        self.assertIn("fallback", result["message"])

    def test_missing_model_file_is_reported(self):
        with patch("backend.app.MODEL_PATH", Path("missing-model.joblib")):
            with self.assertRaises(FileNotFoundError):
                _load_model()

    def test_inference_failure_uses_labeled_rule_fallback(self):
        class BrokenModel:
            classes_ = (0, 1)

            def predict(self, messages):
                raise RuntimeError("model unavailable")

            def predict_proba(self, messages):
                raise RuntimeError("model unavailable")

        app.extensions["sms_model"] = BrokenModel()

        response = self.client.post(
            "/analyze",
            json={"message": "A normal note"},
        )

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            result["analysis_status"],
            "Rule-based fallback (English indicators only)",
        )
        self.assertEqual(result["analysis_source"], "rules")
        self.assertIn("inference failed", result["message"])
>>>>>>> 41e081489f9316eaa045ba44d10b224b507a29d7

    def test_invalid_json_and_empty_message_are_rejected(self):
        invalid_json = self.client.post(
            "/analyze",
            data="not json",
            content_type="application/json",
        )
        empty_message = self.client.post("/analyze", json={"message": "  "})

        self.assertEqual(invalid_json.status_code, 400)
        self.assertEqual(empty_message.status_code, 400)

    def test_non_string_message_is_rejected(self):
        response = self.client.post("/analyze", json={"message": 42})
<<<<<<< HEAD
        self.assertEqual(response.status_code, 400)

    def test_home_route_still_works(self):
        response = self.client.get("/")
        self.assertEqual(response.status_code, 200)
=======

        self.assertEqual(response.status_code, 400)
>>>>>>> 41e081489f9316eaa045ba44d10b224b507a29d7


if __name__ == "__main__":
    unittest.main()
