import unittest

from backend.app import app


class AnalyzeApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()

    def test_sms_prediction_returns_structured_response(self):
        response = self.client.post(
            "/analyze",
            json={"message": "Urgent, claim your prize now"},
        )

        self.assertEqual(response.status_code, 200)
        result = response.get_json()
        self.assertIn(result["risk_level"], {"HIGH", "MEDIUM", "LOW"})
        self.assertEqual(result["analysis_source"] in {"hybrid", "ml", "rules"}, True)
        self.assertIn("recommended_action", result)
        self.assertEqual(result["received_text"], "Urgent, claim your prize now")

    def test_ham_prediction_does_not_claim_guaranteed_safety(self):
        response = self.client.post(
            "/analyze",
            json={"message": "I will call you tomorrow"},
        )

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertIn("safety", result["message"].lower())

    def test_rule_indicators_are_returned(self):
        response = self.client.post(
            "/analyze",
            json={"message": "Send your OTP now and claim your prize"},
        )

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertIn("SMS model prediction:", result["reasons"][0])
        self.assertGreaterEqual(len(result["reasons"]), 2)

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
        self.assertEqual(response.status_code, 400)

    def test_home_route_still_works(self):
        response = self.client.get("/")
        self.assertEqual(response.status_code, 200)


if __name__ == "__main__":
    unittest.main()
