import unittest
from unittest.mock import patch

from backend.app import app
from backend.services.url_classifier import clear_model_cache


class FakeURLModel:
    classes_ = ("legitimate", "phishing")

    def predict(self, _features):
        del _features
        return ["phishing"]

    def predict_proba(self, _features):
        del _features
        return [[0.08, 0.92]]


class URLAnalysisApiTests(unittest.TestCase):
    def setUp(self):
        clear_model_cache()
        self.client = app.test_client()

    def tearDown(self):
        clear_model_cache()

    def _post_valid_url(self):
        return self.client.post(
            "/api/analyze-url/",
            json={"url": "https://login.example.test/account"},
        )

    def test_valid_url_request_succeeds(self):
        with patch(
            "backend.services.url_classifier.load_model",
            return_value=FakeURLModel(),
        ):
            response = self._post_valid_url()

        self.assertEqual(response.status_code, 200)
        self.assertTrue(response.get_json()["success"])
        self.assertEqual(
            response.get_json()["url"],
            "https://login.example.test/account",
        )

    def test_checked_in_url_model_is_available_to_api(self):
        response = self._post_valid_url()

        self.assertEqual(response.status_code, 200)
        self.assertTrue(response.get_json()["success"])

    def test_prediction_response_has_expected_fields_and_disclaimer(self):
        with patch(
            "backend.services.url_classifier.load_model",
            return_value=FakeURLModel(),
        ):
            response = self._post_valid_url()

        body = response.get_json()
        self.assertEqual(
            set(body),
            {
                "success",
                "url",
                "predicted_class",
                "model_score",
                "warning",
                "disclaimer",
            },
        )
        self.assertEqual(body["predicted_class"], "phishing")
        self.assertEqual(body["model_score"], 0.92)
        self.assertIn("Do not open", body["warning"])
        self.assertIn("not every malicious URL", body["disclaimer"])

    def test_missing_url_is_rejected(self):
        response = self.client.post("/api/analyze-url/", json={})

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "invalid_url")

    def test_empty_url_is_rejected(self):
        response = self.client.post(
            "/api/analyze-url/",
            json={"url": "  "},
        )

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "empty_url")

    def test_malformed_url_is_rejected(self):
        response = self.client.post(
            "/api/analyze-url/",
            json={"url": "not a url"},
        )

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "malformed_url")

    def test_excessively_long_url_is_rejected(self):
        response = self.client.post(
            "/api/analyze-url/",
            json={"url": "https://example.com/" + "a" * 2048},
        )

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "url_too_long")

    def test_malformed_json_is_rejected(self):
        response = self.client.post(
            "/api/analyze-url/",
            data="{not json}",
            content_type="application/json",
        )
        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "invalid_json")

    def test_invalid_content_type_is_rejected(self):
        response = self.client.post(
            "/api/analyze-url/",
            data='{"url":"https://example.com"}',
            content_type="text/plain",
        )
        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "invalid_content_type")

    def test_unsupported_http_method_is_rejected(self):
        response = self.client.get("/api/analyze-url/")
        self.assertEqual(response.status_code, 405)
        self.assertEqual(response.get_json()["error"], "method_not_allowed")

    def test_prediction_failure_returns_safe_service_error(self):
        with patch(
            "backend.services.url_classifier.load_model",
            return_value=FakeURLModel(),
        ), patch(
            "backend.services.url_classifier.predict_url",
            side_effect=RuntimeError("private prediction detail"),
        ):
            response = self._post_valid_url()

        self.assertEqual(response.status_code, 503)
        body = response.get_json()
        self.assertEqual(body["error"], "service_unavailable")
        self.assertNotIn("private prediction detail", response.get_data(as_text=True))

    def test_unexpected_model_output_returns_safe_service_error(self):
        class InvalidModel(FakeURLModel):
            def predict(self, _features):
                del _features
                return ["unknown"]

        with patch(
            "backend.services.url_classifier.load_model",
            return_value=InvalidModel(),
        ):
            response = self._post_valid_url()

        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.get_json()["error"], "service_unavailable")

    def test_model_is_loaded_once_for_repeated_requests(self):
        with patch(
            "backend.services.url_classifier.load_model",
            return_value=FakeURLModel(),
        ) as load_model:
            first = self._post_valid_url()
            second = self._post_valid_url()

        self.assertEqual(first.status_code, 200)
        self.assertEqual(second.status_code, 200)
        load_model.assert_called_once()

    def test_model_loading_failure_returns_safe_service_error(self):
        with patch(
            "backend.services.url_classifier.load_model",
            side_effect=FileNotFoundError("private model path"),
        ):
            response = self._post_valid_url()

        self.assertEqual(response.status_code, 503)
        body = response.get_json()
        self.assertEqual(body["error"], "service_unavailable")
        self.assertNotIn("private model path", response.get_data(as_text=True))
        self.assertNotIn("Traceback", response.get_data(as_text=True))


if __name__ == "__main__":
    unittest.main()
