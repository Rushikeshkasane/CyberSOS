import unittest
from pathlib import Path
from unittest.mock import patch

from backend.app import app
from services.marathi_classifier import clear_model_cache


class MarathiClassifierApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()
        self.original_model_path = app.config.get("CYBERSOS_MARATHI_MODEL_PATH")
        clear_model_cache()

    def tearDown(self):
        app.config["CYBERSOS_MARATHI_MODEL_PATH"] = self.original_model_path
        clear_model_cache()

    def test_devanagari_roman_and_mixed_messages_return_binary_result(self):
        for message in (
            "तुमचा OTP कोणालाही सांगू नका.",
            "Aaj sandhyakali ghari lavkar yein, kalji karu nako.",
            "तुमचे खाते verify करण्यासाठी link उघडा.",
        ):
            with self.subTest(message=message):
                response = self.client.post(
                    "/api/predict-marathi",
                    json={"message": message},
                )

                self.assertEqual(response.status_code, 200)
                result = response.get_json()
                self.assertTrue(result["success"])
                self.assertEqual(result["language"], "Marathi")
                self.assertEqual(
                    result["classification_type"],
                    "binary_spam_detection",
                )
                self.assertIn(result["prediction"], {"HAM", "SPAM"})
                self.assertEqual(result["model_name"], "marathi_advanced_v3")
                self.assertEqual(result["reasons"], [])
                self.assertIn(result["risk_level"], {"LOW", "MEDIUM"})
                self.assertTrue(result["recommended_action"])
                self.assertNotIn("confidence", result)

    def test_invalid_json_empty_non_string_and_oversized_input_are_rejected(self):
        invalid_json = self.client.post(
            "/api/predict-marathi",
            data="{",
            content_type="application/json",
        )
        empty = self.client.post(
            "/api/predict-marathi",
            json={"message": " \t "},
        )
        non_string = self.client.post(
            "/api/predict-marathi",
            json={"message": 42},
        )
        oversized = self.client.post(
            "/api/predict-marathi",
            json={"message": "अ" * 5001},
        )

        self.assertEqual(invalid_json.status_code, 400)
        self.assertEqual(invalid_json.get_json()["error"], "invalid_json")
        self.assertEqual(empty.status_code, 400)
        self.assertEqual(empty.get_json()["error"], "empty_message")
        self.assertEqual(non_string.status_code, 400)
        self.assertEqual(non_string.get_json()["error"], "invalid_message")
        self.assertEqual(oversized.status_code, 400)
        self.assertEqual(oversized.get_json()["error"], "message_too_long")

    def test_missing_model_returns_controlled_service_unavailable(self):
        missing_path = Path(app.root_path).parent / "missing_marathi_model.joblib"
        app.config["CYBERSOS_MARATHI_MODEL_PATH"] = str(missing_path)
        clear_model_cache()

        response = self.client.post(
            "/api/predict-marathi",
            json={"message": "मी संध्याकाळी घरी येईन."},
        )

        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.get_json()["error"], "service_unavailable")
        self.assertNotIn(str(missing_path), response.get_data(as_text=True))
        self.assertNotIn("Traceback", response.get_data(as_text=True))

    def test_incompatible_model_and_inference_failure_return_errors(self):
        class InvalidModel:
            classes_ = (0, 1, 2)

            def predict(self, messages):
                return [0]

        app.config["CYBERSOS_MARATHI_MODEL_PATH"] = "mock-invalid-model.joblib"
        with patch(
            "services.marathi_classifier.joblib.load",
            return_value=InvalidModel(),
        ):
            clear_model_cache()
            invalid_model = self.client.post(
                "/api/predict-marathi",
                json={"message": "एक साधा संदेश."},
            )

        self.assertEqual(invalid_model.status_code, 503)
        self.assertEqual(
            invalid_model.get_json()["error"],
            "service_unavailable",
        )

        class BrokenModel:
            classes_ = ("ham", "spam")

            def predict(self, messages):
                raise RuntimeError("internal detail")

        with patch(
            "services.marathi_classifier._load_pipeline",
            return_value=BrokenModel(),
        ):
            inference_error = self.client.post(
                "/api/predict-marathi",
                json={"message": "एक साधा संदेश."},
            )

        self.assertEqual(inference_error.status_code, 500)
        self.assertEqual(
            inference_error.get_json()["error"],
            "prediction_failed",
        )
        self.assertNotIn("internal detail", inference_error.get_data(as_text=True))


if __name__ == "__main__":
    unittest.main()
