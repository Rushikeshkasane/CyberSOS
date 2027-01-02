import unittest
from unittest.mock import patch

from backend.app import app


class QRPayloadApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()

    def post_payload(self, payload, payload_type="URL"):
        return self.client.post(
            "/api/qr/analyze",
            json={"payload": payload, "payload_type": payload_type},
        )

    def test_valid_url_payload(self):
        response = self.post_payload("https://example.com", "URL")

        self.assertEqual(response.status_code, 200)
        result = response.get_json()
        self.assertTrue(result["success"])
        self.assertEqual(result["payload_type"], "URL")
        self.assertEqual(result["fraud_verdict"], "not_assessed")
        self.assertFalse(result["safety"]["url_opened"])

    def test_valid_upi_uri(self):
        response = self.post_payload(
            "upi://pay?pa=merchant%40okaxis&pn=Merchant&am=25.00&cu=INR",
            "UPI",
        )

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(result["payload_type"], "UPI")
        self.assertFalse(result["safety"]["payment_initiated"])

    def test_upi_suspicious_note_and_malformed_parameter_are_reported(self):
        response = self.post_payload(
            "upi://pay?pa=merchant%40okaxis&tn=Urgent%20send%20OTP&bad",
            "UPI",
        )
        codes = {item["code"] for item in response.get_json()["findings"]}

        self.assertEqual(response.status_code, 200)
        self.assertIn("UPI_SUSPICIOUS_PAYMENT_NOTE", codes)
        self.assertIn("UPI_PARAMETER_MALFORMED", codes)

    def test_upi_unusual_payment_instruction_is_reported(self):
        response = self.post_payload(
            "upi://pay?pa=merchant%40okaxis&tn=Refund%20claim%20now",
            "UPI",
        )
        codes = {item["code"] for item in response.get_json()["findings"]}

        self.assertIn("UPI_SUSPICIOUS_PAYMENT_NOTE", codes)

    def test_plain_text_payload(self):
        response = self.post_payload("A normal note", "TEXT")

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.get_json()["payload_type"], "TEXT")

    def test_other_payload_is_not_executed(self):
        response = self.post_payload("javascript:alert(1)", "OTHER")

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(result["payload_type"], "OTHER")
        self.assertFalse(result["safety"]["payload_executed"])
        self.assertIn(
            "SUSPICIOUS_URI_SCHEME",
            {finding["code"] for finding in result["findings"]},
        )

    def test_unrecognized_uri_scheme_is_not_downgraded_to_text(self):
        response = self.post_payload("ftp://example.com/file", "URL")

        result = response.get_json()
        self.assertEqual(result["payload_type"], "OTHER")
        self.assertEqual(result["risk_level"], "MEDIUM")
        self.assertEqual(result["risk_score"], 25)
        self.assertIn(
            "UNRECOGNIZED_URI_SCHEME",
            {finding["code"] for finding in result["findings"]},
        )

    def test_legitimate_wifi_qr_is_not_marked_high_risk(self):
        payload = "WIFI:T:WPA;S:HomeNetwork;P:secret-passphrase;;"
        response = self.post_payload(payload, "OTHER")

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(result["payload_type"], "OTHER")
        self.assertEqual(result["risk_level"], "LOW")
        self.assertEqual(result["risk_score"], 0)
        self.assertIn(
            "WIFI_CONFIGURATION_DETECTED",
            {finding["code"] for finding in result["findings"]},
        )
        self.assertNotIn(payload, response.get_data(as_text=True))
        self.assertFalse(result["safety"]["payload_executed"])

    def test_malformed_wifi_like_scheme_is_not_treated_as_valid_wifi(self):
        response = self.post_payload("WIFI:unknown-format", "OTHER")

        result = response.get_json()
        self.assertEqual(result["payload_type"], "OTHER")
        self.assertEqual(result["risk_level"], "MEDIUM")
        self.assertEqual(result["risk_score"], 20)
        self.assertIn(
            "UNRECOGNIZED_URI_SCHEME",
            {item["code"] for item in result["findings"]},
        )

    def test_supported_contact_and_location_uris_are_not_high_risk_by_scheme(self):
        for payload in (
            "mailto:user@example.com",
            "tel:+15551234567",
            "geo:1,2",
            "bitcoin:bc1qexample",
        ):
            with self.subTest(payload_type=payload.split(":", 1)[0]):
                response = self.post_payload(payload, "OTHER")
                result = response.get_json()
                self.assertEqual(result["risk_level"], "LOW")
                self.assertEqual(result["risk_score"], 0)

    def test_unknown_scheme_and_executable_scheme_have_distinct_risk(self):
        unknown = self.post_payload("customapp:item", "OTHER").get_json()
        executable = self.post_payload("javascript:alert(1)", "OTHER").get_json()

        self.assertEqual((unknown["risk_level"], unknown["risk_score"]), ("MEDIUM", 20))
        self.assertEqual(
            (executable["risk_level"], executable["risk_score"]),
            ("HIGH", 50),
        )

    def test_malformed_url_is_reported(self):
        response = self.post_payload("https://[invalid", "URL")

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertIn(
            "MALFORMED_URL",
            {finding["code"] for finding in result["findings"]},
        )

    def test_ip_based_url_is_high_risk(self):
        response = self.post_payload("https://192.0.2.1/login", "URL")

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(result["risk_level"], "HIGH")
        self.assertEqual(result["risk_score"], 50)
        self.assertIn(
            "IP_BASED_URL",
            {finding["code"] for finding in result["findings"]},
        )

    def test_url_shortener_is_reported(self):
        response = self.post_payload("https://bit.ly/abc123", "URL")
        codes = {item["code"] for item in response.get_json()["findings"]}

        self.assertEqual(response.status_code, 200)
        self.assertIn("KNOWN_URL_SHORTENER", codes)

    def test_redirect_parameter_is_reported(self):
        response = self.post_payload(
            "https://example.com/?next=https%3A%2F%2Felsewhere.example",
            "URL",
        )
        codes = {item["code"] for item in response.get_json()["findings"]}

        self.assertEqual(response.status_code, 200)
        self.assertIn("REDIRECT_LIKE_PARAMETER", codes)

    def test_empty_payload_is_rejected(self):
        response = self.post_payload("  ", "TEXT")

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "empty_payload")

    def test_invalid_payload_type_is_rejected(self):
        response = self.post_payload("hello", "IMAGE")

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "invalid_payload_type")

    def test_oversized_payload_is_rejected(self):
        response = self.post_payload("a" * 5001, "TEXT")

        self.assertEqual(response.status_code, 413)
        self.assertEqual(response.get_json()["error"], "payload_too_long")

    def test_unicode_text_is_preserved(self):
        payload = "तुमचा OTP कोणालाही सांगू नका."
        response = self.post_payload(payload, "TEXT")

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(result["payload_type"], "TEXT")
        self.assertGreater(result["risk_score"], 0)
        self.assertIn(
            "CREDENTIAL_REQUEST_LANGUAGE",
            {item["code"] for item in result["findings"]},
        )

    def test_hindi_unicode_text_is_analyzed_without_parse_failure(self):
        response = self.post_payload("तुरंत भुगतान करें", "TEXT")

        result = response.get_json()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(result["payload_type"], "TEXT")
        self.assertGreater(result["risk_score"], 0)
        self.assertIn(
            "PAYMENT_REQUEST_LANGUAGE",
            {item["code"] for item in result["findings"]},
        )

    def test_embedded_short_url_in_text_is_flagged(self):
        response = self.post_payload(
            "Pay now at https://bit.ly/example",
            "TEXT",
        )
        codes = {item["code"] for item in response.get_json()["findings"]}

        self.assertIn("URL_EMBEDDED_IN_TEXT", codes)
        self.assertIn("KNOWN_URL_SHORTENER", codes)
        self.assertFalse(response.get_json()["safety"]["url_opened"])

    def test_unsafe_uri_embedded_in_text_is_flagged(self):
        response = self.post_payload(
            "Do not run javascript:alert(1)",
            "TEXT",
        )
        codes = {item["code"] for item in response.get_json()["findings"]}

        self.assertIn("URL_EMBEDDED_IN_TEXT", codes)
        self.assertIn("SUSPICIOUS_URL_SCHEME", codes)
        self.assertFalse(response.get_json()["safety"]["payload_executed"])

    def test_client_payload_type_is_not_trusted(self):
        response = self.post_payload("https://example.com", "TEXT")

        result = response.get_json()
        self.assertEqual(result["payload_type"], "URL")
        self.assertIn(
            "CLIENT_PAYLOAD_TYPE_MISMATCH",
            {item["code"] for item in result["findings"]},
        )

    def test_upi_declared_as_url_is_classified_from_payload(self):
        response = self.post_payload(
            "upi://pay?pa=merchant%40okaxis&cu=INR",
            "URL",
        )

        result = response.get_json()
        self.assertEqual(result["payload_type"], "UPI")
        self.assertEqual(result["risk_score"], 5)
        self.assertIn(
            "CLIENT_PAYLOAD_TYPE_MISMATCH",
            {item["code"] for item in result["findings"]},
        )

    def test_plain_text_declared_as_upi_is_classified_from_payload(self):
        response = self.post_payload("A normal note", "UPI")

        result = response.get_json()
        self.assertEqual(result["payload_type"], "TEXT")
        self.assertEqual(result["risk_score"], 5)
        self.assertIn(
            "CLIENT_PAYLOAD_TYPE_MISMATCH",
            {item["code"] for item in result["findings"]},
        )

    def test_missing_payload_is_rejected(self):
        response = self.client.post(
            "/api/qr/analyze",
            json={"payload_type": "TEXT"},
        )

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "invalid_payload")

    def test_malformed_json_is_rejected(self):
        response = self.client.post(
            "/api/qr/analyze",
            data="{",
            content_type="application/json",
        )

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "invalid_json")

    def test_oversized_request_body_returns_structured_error(self):
        response = self.client.post(
            "/api/qr/analyze",
            data='{"payload":"' + ("a" * 70_000) + '","payload_type":"TEXT"}',
            content_type="application/json",
        )

        self.assertEqual(response.status_code, 413)
        self.assertTrue(response.is_json)
        self.assertEqual(response.get_json()["error"], "payload_too_long")

    def test_internal_processing_error_is_structured(self):
        with patch(
            "qr_inspection.routes.analyze_payload",
            side_effect=RuntimeError("test failure"),
        ):
            response = self.post_payload("https://example.com", "URL")

        self.assertEqual(response.status_code, 500)
        self.assertEqual(
            response.get_json()["error"],
            "internal_processing_error",
        )
        self.assertNotIn("Traceback", response.get_data(as_text=True))
        self.assertNotIn("https://example.com", response.get_data(as_text=True))

    def test_existing_sms_analyze_endpoint_still_works(self):
        response = self.client.post(
            "/analyze",
            json={"message": "A routine message with no request."},
        )

        self.assertEqual(response.status_code, 200)
        self.assertIn("risk_level", response.get_json())


if __name__ == "__main__":
    unittest.main()
