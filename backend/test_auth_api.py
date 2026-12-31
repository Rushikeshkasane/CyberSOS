import unittest
import uuid
from datetime import timedelta

from flask_jwt_extended import create_access_token

from backend.app import app
from backend.auth.models import TokenBlocklist, User
from backend.extensions import db


class AuthenticationApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()
        self.email = f"{uuid.uuid4().hex}@example.test"
        self.user_id = None
        self.token_ids = []

    def tearDown(self):
        with app.app_context():
            if self.user_id is not None:
                user = db.session.get(User, self.user_id)
                if user is not None:
                    db.session.delete(user)
            for token_id in self.token_ids:
                revoked_token = db.session.get(TokenBlocklist, token_id)
                if revoked_token is not None:
                    db.session.delete(revoked_token)
            db.session.commit()

    def register(self):
        response = self.client.post(
            "/api/auth/register",
            json={
                "name": "CyberSOS Tester",
                "email": self.email,
                "password": "correct horse battery",
            },
        )
        if response.status_code == 201:
            self.user_id = response.get_json()["user"]["id"]
        return response

    def test_registration_hashes_password_and_does_not_return_hash(self):
        response = self.register()

        self.assertEqual(response.status_code, 201)
        self.assertNotIn("password_hash", response.get_json()["user"])
        with app.app_context():
            user = db.session.get(User, self.user_id)
            self.assertNotEqual(user.password_hash, "correct horse battery")
            self.assertTrue(user.check_password("correct horse battery"))

    def test_duplicate_email_is_rejected_case_insensitively(self):
        self.assertEqual(self.register().status_code, 201)
        duplicate = self.client.post(
            "/api/auth/register",
            json={
                "name": "Another Name",
                "email": self.email.upper(),
                "password": "correct horse battery",
            },
        )

        self.assertEqual(duplicate.status_code, 409)

    def test_invalid_registration_fields_are_rejected(self):
        for payload in (
            {"name": 7, "email": self.email, "password": "correct horse battery"},
            {"name": "Name", "email": "not-an-email", "password": "correct horse battery"},
            {"name": "Name", "email": self.email, "password": "short"},
        ):
            with self.subTest(payload=payload):
                response = self.client.post("/api/auth/register", json=payload)
                self.assertEqual(response.status_code, 400)

    def test_login_and_me_return_public_user_fields(self):
        self.assertEqual(self.register().status_code, 201)
        login = self.client.post(
            "/api/auth/login",
            json={"email": self.email, "password": "correct horse battery"},
        )

        self.assertEqual(login.status_code, 200)
        body = login.get_json()
        self.assertTrue(body["access_token"])
        self.assertNotIn("password_hash", body["user"])

        me = self.client.get(
            "/api/auth/me",
            headers={"Authorization": f"Bearer {body['access_token']}"},
        )
        self.assertEqual(me.status_code, 200)
        self.assertEqual(me.get_json()["user"]["email"], self.email)
        self.assertNotIn("password_hash", me.get_json()["user"])

    def test_invalid_login_and_missing_token_are_rejected(self):
        self.assertEqual(self.register().status_code, 201)
        invalid_login = self.client.post(
            "/api/auth/login",
            json={"email": self.email, "password": "incorrect password"},
        )
        missing_token = self.client.get("/api/auth/me")
        malformed_token = self.client.get(
            "/api/auth/me",
            headers={"Authorization": "Bearer not-a-jwt"},
        )

        self.assertEqual(invalid_login.status_code, 401)
        self.assertEqual(missing_token.status_code, 401)
        self.assertEqual(malformed_token.status_code, 401)

    def test_expired_token_is_rejected(self):
        self.assertEqual(self.register().status_code, 201)
        with app.app_context():
            token = create_access_token(
                identity=str(self.user_id),
                expires_delta=timedelta(seconds=-1),
            )

        response = self.client.get(
            "/api/auth/me",
            headers={"Authorization": f"Bearer {token}"},
        )
        self.assertEqual(response.status_code, 401)

    def test_logout_revokes_token_for_protected_routes(self):
        self.assertEqual(self.register().status_code, 201)
        login = self.client.post(
            "/api/auth/login",
            json={"email": self.email, "password": "correct horse battery"},
        )
        token = login.get_json()["access_token"]
        headers = {"Authorization": f"Bearer {token}"}

        logout = self.client.post("/api/auth/logout", headers=headers)
        self.assertEqual(logout.status_code, 200)
        self.assertEqual(self.client.get("/api/auth/me", headers=headers).status_code, 401)

        with app.app_context():
            from flask_jwt_extended import decode_token

            self.token_ids.append(decode_token(token)["jti"])


if __name__ == "__main__":
    unittest.main()
