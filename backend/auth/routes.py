
import re

from flask import Blueprint, request, jsonify
from flask_jwt_extended import (
    create_access_token,
    jwt_required,
    get_jwt_identity,
    get_jwt
)
from sqlalchemy.exc import IntegrityError

from backend.extensions import db
from backend.auth.models import TokenBlocklist, User


auth_bp = Blueprint("auth", __name__, url_prefix="/api/auth")


# ==========================================
# 1. USER REGISTRATION
# ==========================================

@auth_bp.route("/register", methods=["POST"])
def register():

    data = request.get_json(silent=True)

    if not isinstance(data, dict):
        return jsonify({
            "success": False,
            "message": "Valid JSON data is required."
        }), 400

    name = data.get("name")
    email = data.get("email")
    password = data.get("password", "")

    if not isinstance(name, str) or not isinstance(email, str):
        return jsonify({
            "success": False,
            "message": "Invalid name or email."
        }), 400

    if not isinstance(password, str):
        return jsonify({
            "success": False,
            "message": "Invalid password."
        }), 400

    name = name.strip()
    email = email.strip().lower()

    if not name or not email or not password:
        return jsonify({
            "success": False,
            "message": "All fields are required."
        }), 400

    if len(name) > 100:
        return jsonify({
            "success": False,
            "message": "Name is too long."
        }), 400

    if len(email) > 255 or not re.fullmatch(
        r"[^@\s]+@[^@\s]+\.[^@\s]+",
        email
    ):
        return jsonify({
            "success": False,
            "message": "Enter a valid email address."
        }), 400

    if len(password) < 8 or len(password) > 128:
        return jsonify({
            "success": False,
            "message": "Password must contain 8 to 128 characters."
        }), 400

    existing_user = User.query.filter_by(email=email).first()

    if existing_user:
        return jsonify({
            "success": False,
            "message": "Email is already registered."
        }), 409

    user = User(name=name, email=email)
    user.set_password(password)
    db.session.add(user)

    try:
        db.session.commit()
    except IntegrityError:
        db.session.rollback()
        return jsonify({
            "success": False,
            "message": "Email is already registered."
        }), 409

    return jsonify({
        "success": True,
        "message": "Registration successful.",
        "user": user.to_dict()
    }), 201


# ==========================================
# 2. USER LOGIN
# ==========================================

@auth_bp.route("/login", methods=["POST"])
def login():

    data = request.get_json(silent=True)

    if not isinstance(data, dict):
        return jsonify({
            "success": False,
            "message": "Valid JSON data is required."
        }), 400

    email = data.get("email", "")
    password = data.get("password", "")

    if (
        not isinstance(email, str)
        or not isinstance(password, str)
        or not email.strip()
        or not password
    ):
        return jsonify({
            "success": False,
            "message": "Invalid credentials."
        }), 400

    email = email.strip().lower()

    user = User.query.filter_by(email=email).first()

    if not user or not user.check_password(password):

        return jsonify({
            "success": False,
            "message": "Invalid email or password."
        }), 401

    access_token = create_access_token(
        identity=str(user.id)
    )

    return jsonify({
        "success": True,
        "message": "Login successful.",
        "access_token": access_token,
        "user": user.to_dict()
    }), 200


# ==========================================
# 3. GET LOGGED-IN USER
# ==========================================

@auth_bp.route("/me", methods=["GET"])
@jwt_required()
def get_current_user():

    user_id = get_jwt_identity()

    if not isinstance(user_id, str) or not user_id.isdecimal():
        return jsonify({
            "success": False,
            "message": "Authorization token is invalid."
        }), 401

    user = db.session.get(User, int(user_id))

    if not user:
        return jsonify({
            "success": False,
            "message": "User not found."
        }), 404

    return jsonify({
        "success": True,
        "user": user.to_dict()
    }), 200


@auth_bp.route("/logout", methods=["POST"])
@jwt_required()
def logout():
    token_id = get_jwt()["jti"]
    db.session.add(TokenBlocklist(jti=token_id))
    db.session.commit()

    return jsonify({
        "success": True,
        "message": "Logout successful."
    }), 200
