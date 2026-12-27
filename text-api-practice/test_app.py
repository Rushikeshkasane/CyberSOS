import unittest
from unittest.mock import patch

import app as movie_app


class FakePipeline:
    def predict(self, reviews):
        return ["positive" if "excellent" in reviews[0].lower() else "negative"]


class MovieReviewAppTests(unittest.TestCase):
    def setUp(self):
        self.client = movie_app.app.test_client()
        self.model_patch = patch.object(movie_app, "model", FakePipeline())
        self.model_patch.start()

    def tearDown(self):
        self.model_patch.stop()

    def test_home_serves_review_form(self):
        response = self.client.get("/")
        self.assertEqual(response.status_code, 200)
        self.assertIn(b'id="review-form"', response.data)

    def test_predict_returns_pipeline_label(self):
        response = self.client.post(
            "/predict",
            json={"text": "The movie was excellent"},
        )
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.get_json(), {"sentiment": "positive"})

    def test_predict_rejects_missing_or_blank_text(self):
        missing = self.client.post("/predict", json={})
        blank = self.client.post("/predict", json={"text": "  "})
        invalid_json = self.client.post(
            "/predict",
            data="not json",
            content_type="application/json",
        )

        self.assertEqual(missing.status_code, 400)
        self.assertEqual(blank.status_code, 400)
        self.assertEqual(invalid_json.status_code, 400)

    def test_missing_pipeline_returns_actionable_error(self):
        with patch.object(movie_app, "model", None):
            response = self.client.post(
                "/predict",
                json={"text": "A review"},
            )
        self.assertEqual(response.status_code, 503)
        self.assertIn("movie_review_pipeline.joblib", response.get_json()["error"])


if __name__ == "__main__":
    unittest.main()
