import unittest

from backend.app import app


class AnalysisRulesTests(unittest.TestCase):
    def test_requested_sample_messages(self):
        client = app.test_client()
        cases = [
            ("Your bank account will be blocked. Share your OTP now.", "HIGH"),
            ("You won a prize. Pay ₹499 to claim it.", "HIGH"),
            ("Never share your OTP with anyone.", "LOW"),
            ("Your electricity bill was paid successfully.", "LOW"),
            ("तुमचे खाते बंद होईल. लगेच OTP सांगा.", "HIGH"),
            ("आपकी नौकरी पक्की है। पहले 999 रुपये जमा करें।", "HIGH"),
            ("Tumcha account block hoil, OTP share kara.", "HIGH"),
        ]
        for message, expected_risk in cases:
            with self.subTest(message=message):
                response = client.post("/analyze", json={"message": message})
                self.assertEqual(response.status_code, 200)
                result = response.get_json()
                self.assertEqual(result["risk_level"], expected_risk)
                self.assertEqual(result["received_text"], message)
                self.assertTrue(result["message"])
                self.assertTrue(result["reasons"])
                self.assertTrue(result["recommended_action"])
                self.assertEqual(result["status"], "rule_based_baseline")

    def test_empty_message_is_rejected(self):
        response = app.test_client().post("/analyze", json={"message": "  "})
        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["status"], "error")

    def test_keyword_mentions_without_a_request_are_not_enough_for_risk(self):
        client = app.test_client()
        messages = [
            "Your bank account statement is ready. Your OTP was sent to your phone.",
            "Your monthly payment has been processed.",
        ]
        for message in messages:
            with self.subTest(message=message):
                response = client.post("/analyze", json={"message": message})
                self.assertEqual(response.status_code, 200)
                self.assertEqual(response.get_json()["risk_level"], "LOW")

    def test_safety_warning_does_not_hide_a_separate_credential_request(self):
        response = app.test_client().post(
            "/analyze",
            json={"message": "Never share your OTP. Share your PIN to continue."},
        )
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.get_json()["risk_level"], "HIGH")

    def test_malformed_json_is_rejected(self):
        response = app.test_client().post(
            "/analyze",
            data="{broken",
            content_type="application/json",
        )
        self.assertEqual(response.status_code, 400)

    def test_missing_or_non_string_message_is_rejected(self):
        client = app.test_client()
        self.assertEqual(client.post("/analyze", json={}).status_code, 400)
        self.assertEqual(client.post("/analyze", json={"message": 42}).status_code, 400)

    def test_valid_request_returns_dashboard_fields(self):
        response = app.test_client().post(
            "/analyze",
            json={"message": "Never share your OTP with anyone."},
        )
        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            set(response.get_json()),
            {
                "status",
                "risk_level",
                "message",
                "reasons",
                "recommended_action",
                "received_text",
            },
        )


if __name__ == "__main__":
    unittest.main()
