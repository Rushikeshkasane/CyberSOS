import unittest
from unittest.mock import patch

from backend.app import app


class AndroidApiContractTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()

    def test_health_endpoint_returns_success(self):
        response = self.client.get("/")

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.get_json()["status"], "success")

    def test_login_and_registration_are_explicitly_unimplemented(self):
        requests = (
            ("/login", {"email": "user@example.test", "password": "dummy"}),
            (
                "/register",
                {
                    "full_name": "Test User",
                    "email": "user@example.test",
                    "mobile_number": "+910000000000",
                    "preferred_language": "en",
                    "password": "dummy",
                    "terms_accepted": True,
                },
            ),
        )

        for path, payload in requests:
            with self.subTest(path=path):
                response = self.client.post(path, json=payload)

                self.assertEqual(response.status_code, 404)
                self.assertTrue(response.is_json)
                self.assertFalse(response.get_json()["success"])
                self.assertEqual(
                    response.get_json()["error"],
                    "endpoint_not_implemented",
                )

    def test_android_message_endpoint_returns_expected_contract(self):
        response = self.client.post(
            "/analyze",
            json={"message": "Please verify this notification."},
        )

        self.assertEqual(response.status_code, 200)
        body = response.get_json()
        self.assertEqual(body["status"], "success")
        for field in (
            "risk_level",
            "message",
            "reasons",
            "recommended_action",
            "received_text",
        ):
            self.assertIn(field, body)

    def test_android_message_endpoint_rejects_empty_or_malformed_input(self):
        empty = self.client.post("/analyze", json={"message": "  "})
        malformed = self.client.post(
            "/analyze",
            data="{",
            content_type="application/json",
        )

        self.assertEqual(empty.status_code, 400)
        self.assertIn("non-empty", empty.get_json()["message"])
        self.assertEqual(malformed.status_code, 400)
        self.assertTrue(malformed.is_json)

    def test_android_message_endpoint_reports_model_inference_failure(self):
        with patch(
            "backend.app.sms_predictor.predict",
            side_effect=RuntimeError("private inference detail"),
        ):
            response = self.client.post(
                "/analyze",
                json={"message": "Please verify this notification."},
            )

        self.assertEqual(response.status_code, 503)
        body = response.get_json()
        self.assertEqual(body["error"], "service_unavailable")
        self.assertNotIn(
            "private inference detail",
            response.get_data(as_text=True),
        )

    def test_portable_sms_endpoint_returns_success_json(self):
        response = self.client.post(
            "/api/predict-sms",
            json={"message": "Please verify this notification."},
        )

        self.assertEqual(response.status_code, 200)
        body = response.get_json()
        self.assertEqual(body["status"], "success")
        self.assertIn("label", body)
        self.assertIn("warning", body)

    def test_qr_endpoint_matches_android_request_and_response_contract(self):
        response = self.client.post(
            "/api/qr/analyze",
            json={
                "payload": "https://example.test",
                "payload_type": "URL",
            },
        )

        self.assertEqual(response.status_code, 200)
        body = response.get_json()
        self.assertTrue(body["success"])
        self.assertEqual(body["payload_type"], "URL")
        self.assertIn("risk_level", body)
        self.assertIn("recommended_action", body)


if __name__ == "__main__":
    unittest.main()
