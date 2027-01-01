import os

from flask_limiter import Limiter
from flask_limiter.util import get_remote_address


limiter = Limiter(
    key_func=get_remote_address,
    default_limits=[],
    storage_uri=os.environ.get("RATELIMIT_STORAGE_URI", "memory://"),
    strategy="moving-window"
)


def initialize_rate_limiter(app):
    production = (
        os.environ.get("CYBERSOS_ENV", "").casefold() == "production"
        or app.config.get("ENVIRONMENT", "").casefold() == "production"
    )
    storage_uri = os.environ.get("RATELIMIT_STORAGE_URI", "memory://")
    if production and storage_uri.startswith("memory://"):
        raise RuntimeError(
            "RATELIMIT_STORAGE_URI must be a shared store such as Redis in production."
        )
    app.config["RATELIMIT_STORAGE_URI"] = storage_uri
    limiter.init_app(app)


def initialize_rate_limiter_for_blueprint(setup_state):
    initialize_rate_limiter(setup_state.app)
