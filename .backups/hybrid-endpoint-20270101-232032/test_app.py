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
