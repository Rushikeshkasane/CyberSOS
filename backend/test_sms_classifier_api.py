import unittest
from pathlib import Path
from unittest.mock import patch

from backend.app import app
from services.sms_classifier import (
    HAM_RESULT,
    SPAM_RESULT,
    classify_sms,
    clear_model_cache,
)


class SmsClassifierApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()
        self.original_model_path = app.config.get("CYBERSOS_SMS_MODEL_PATH")
        clear_model_cache()

    def tearDown(self):
        app.config["CYBERSOS_SMS_MODEL_PATH"] = self.original_model_path
        clear_model_cache()

    def _assert_mocked_prediction(self, message, result):
        with patch("backend.app.classify_sms", return_value=result) as classify:
            response = self.client.post(
                "/api/analyze-sms/",
                json={"message": message},
            )

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.get_json(), {"success": True, **result})
        classify.assert_called_once_with(message)

    def test_suspicious_marathi_otp_request(self):
        self._assert_mocked_prediction(
            "तुमचे बँक खाते बंद होणार आहे. लगेच OTP पाठवा.",
            SPAM_RESULT,
        )

    def test_suspicious_banking_kyc_message(self):
        self._assert_mocked_prediction(
            "KYC बंद होण्याआधी OTP <OTP> या link वर पाठवा <URL>.",
            SPAM_RESULT,
        )

    def test_genuine_marathi_personal_message(self):
        self._assert_mocked_prediction(
            "मी संध्याकाळी घरी येईन, काळजी करू नकोस.",
            HAM_RESULT,
        )

    def test_genuine_otp_safety_notification(self):
        self._assert_mocked_prediction(
            "तुमचा OTP व्यवहारासाठी आहे. तो कोणाशीही शेअर करू नका.",
            HAM_RESULT,
        )

    def test_roman_marathi_message(self):
        self._assert_mocked_prediction(
            "Aaj sandhyakali ghari lavkar yein, kalji karu nako.",
            HAM_RESULT,
        )

    def test_empty_message_is_rejected(self):
        response = self.client.post(
            "/api/analyze-sms/",
            json={"message": " \t "},
        )

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "empty_message")

    def test_missing_message_is_rejected(self):
        response = self.client.post("/api/analyze-sms/", json={})

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "invalid_message")

    def test_invalid_json_is_rejected_as_json(self):
        response = self.client.post(
            "/api/analyze-sms/",
            data="{",
            content_type="application/json",
        )

        self.assertEqual(response.status_code, 400)
        self.assertTrue(response.is_json)
        self.assertEqual(response.get_json()["error"], "invalid_json")

    def test_unsupported_method_returns_json_405(self):
        response = self.client.get("/api/analyze-sms/")

        self.assertEqual(response.status_code, 405)
        self.assertTrue(response.is_json)
        self.assertEqual(
            response.get_json()["error"],
            "method_not_allowed",
        )

    def test_message_over_limit_is_rejected(self):
        response = self.client.post(
            "/api/analyze-sms/",
            json={"message": "a" * 5001},
        )

        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.get_json()["error"], "message_too_long")

    def test_non_json_content_type_is_rejected(self):
        response = self.client.post(
            "/api/analyze-sms/",
            data='{"message":"hello"}',
            content_type="text/plain",
        )

        self.assertEqual(response.status_code, 400)
        self.assertTrue(response.is_json)
        self.assertEqual(response.get_json()["error"], "invalid_content_type")

<<<<<<< HEAD
    def test_missing_advanced_model_uses_portable_fallback(self):
=======
    def test_missing_model_returns_controlled_503(self):
>>>>>>> 41e081489f9316eaa045ba44d10b224b507a29d7
        missing_path = Path(app.root_path).parent / "missing_sms_model.joblib"
        app.config["CYBERSOS_SMS_MODEL_PATH"] = str(missing_path)
        clear_model_cache()

        response = self.client.post(
            "/api/analyze-sms/",
            json={"message": "A test SMS"},
        )

<<<<<<< HEAD
        self.assertEqual(response.status_code, 200)
        self.assertTrue(response.is_json)
        self.assertEqual(response.get_json()["success"], True)
        self.assertEqual(response.get_json()["model_version"], "portable_fallback")
=======
        self.assertEqual(response.status_code, 503)
        self.assertTrue(response.is_json)
        self.assertEqual(response.get_json()["error"], "service_unavailable")
        self.assertNotIn(str(missing_path), response.get_data(as_text=True))
        self.assertNotIn("Traceback", response.get_data(as_text=True))
>>>>>>> 41e081489f9316eaa045ba44d10b224b507a29d7

    def test_cached_pipeline_is_loaded_once_for_repeated_predictions(self):
        class FakePipeline:
            classes_ = ("ham", "spam")

            def predict(self, messages):
                return ["spam" for _ in messages]

        model_path = Path(app.root_path) / "fake_sms_model.joblib"
        app.config["CYBERSOS_SMS_MODEL_PATH"] = str(model_path)
        clear_model_cache()

        with app.app_context():
            with patch(
                "services.sms_classifier.joblib.load",
                return_value=FakePipeline(),
            ) as load_model:
                first = classify_sms("First message")
                second = classify_sms("Second message")

            self.assertEqual(first["prediction"], "spam")
            self.assertEqual(second["prediction"], "spam")
            load_model.assert_called_once_with(model_path.resolve())

    def test_actual_model_smoke_does_not_assume_expected_labels(self):
        messages = [
            "तुमचे बँक खाते बंद होणार आहे. लगेच OTP पाठवा.",
            "KYC बंद होण्याआधी OTP <OTP> या link वर पाठवा <URL>.",
            "मी संध्याकाळी घरी येईन, काळजी करू नकोस.",
            "तुमचा OTP व्यवहारासाठी आहे. तो कोणाशीही शेअर करू नका.",
            "Aaj sandhyakali ghari lavkar yein, kalji karu nako.",
        ]

        for message in messages:
            with self.subTest(message=message):
                response = self.client.post(
                    "/api/analyze-sms/",
                    json={"message": message},
                )
                self.assertEqual(response.status_code, 200)
                data = response.get_json()
                self.assertIn(data["prediction"], {"spam", "ham"})
<<<<<<< HEAD
                self.assertIn(
                    data["model_version"],
                    {"advanced_v2", "portable_fallback"},
                )
=======
                self.assertEqual(data["model_version"], "advanced_v2")
>>>>>>> 41e081489f9316eaa045ba44d10b224b507a29d7
                if data["prediction"] == "spam":
                    self.assertEqual(data["status"], "suspicious")
                    self.assertEqual(data["risk_level"], "high")
                else:
                    self.assertEqual(data["status"], "likely_safe")
                    self.assertEqual(data["risk_level"], "low")

    def test_existing_home_and_multilingual_routes_still_work(self):
        home = self.client.get("/")
        multilingual = self.client.post(
            "/api/predict-scam/marathi-experimental",
            json={"message": "आज घरी लवकर ये."},
        )

        self.assertEqual(home.status_code, 200)
        self.assertEqual(multilingual.status_code, 200)


if __name__ == "__main__":
    unittest.main()
