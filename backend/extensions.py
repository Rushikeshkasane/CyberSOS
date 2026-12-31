
from flask_sqlalchemy import SQLAlchemy
from flask_jwt_extended import JWTManager

# Shared database and authentication extensions
db = SQLAlchemy()
jwt = JWTManager()
