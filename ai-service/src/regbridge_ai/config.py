"""Settings from REGBRIDGE_AI_* environment variables or a git-ignored env file: .env, or the one named by
REGBRIDGE_AI_ENV_FILE (e.g. .env.real), so the synthetic and the real environment each have their own backend, API key
and model directory."""
import datetime as dt
import os
from pathlib import Path
from typing import Literal

from pydantic import SecretStr, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

ENV_FILE_VARIABLE = "REGBRIDGE_AI_ENV_FILE"


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="REGBRIDGE_AI_", env_file=".env", extra="ignore")

    # which environment this configuration belongs to; every command checks it against the backend's own answer
    # (GET /api/environment) and refuses the other kind
    data_kind: Literal["synthetic", "real"] = "synthetic"

    # backend (HTTP only; never the database)
    backend_url: str = "http://localhost:8080"
    api_key: SecretStr | None = None     # the service account's API key (X-API-Key); never printed
    http_timeout: float = 30.0
    today: dt.date | None = None         # default: today in India; set it to reproduce a run as of a date

    # retrieval
    embedding_model: str = "BAAI/bge-small-en-v1.5"
    model_cache_dir: Path = Path(".cache")
    onnx_threads: int = 4                # fixed, so results don't depend on the machine's core count
    retrieve_k: int = 20

    # suggestions
    suggest_top_k: int = 3
    cold_start_threshold: float = 0.5    # until a trained model sets its own threshold (step 3)

    # learning: models/<data kind> unless set, so the two environments never share a registry
    model_dir: Path | None = None
    recipe: str = "anchored"             # anchored (cold start + corrections, the fix) or lr (the first design)
    audit_share: float = 0.2             # random audit sample per run; promotion is judged on its decisions only
    target_precision: float = 0.8
    exploration_share: float = 0.1
    exploration_max: int = 10
    min_labels: int = 30
    min_per_class: int = 8
    promotion_min_gain: float = 0.01
    seed: int = 42

    @model_validator(mode="after")
    def _model_dir_per_data_kind(self) -> "Settings":
        if self.model_dir is None:
            self.model_dir = Path("models") / self.data_kind
        return self


class EnvironmentMismatch(Exception):
    """This configuration belongs to the other environment than the backend it points at."""


def check_environment(settings: Settings, environment: dict) -> None:
    """Refuses a backend whose database holds the other kind of data than this configuration is for."""
    backend_kind = environment.get("dataKind")
    if backend_kind != settings.data_kind:
        raise EnvironmentMismatch(
            f"this configuration is for the {settings.data_kind} environment (REGBRIDGE_AI_DATA_KIND, env file "
            f"{os.environ.get(ENV_FILE_VARIABLE) or '.env'}), but {settings.backend_url} is the {backend_kind} "
            f"environment. Use that environment's own settings (e.g. {ENV_FILE_VARIABLE}=.env.{backend_kind}).")


def load_settings() -> Settings:
    """The settings, from the env file REGBRIDGE_AI_ENV_FILE names (else .env, if present); environment variables win.
    A named file that doesn't exist is an error, never a quiet fallback to the defaults (which are synthetic)."""
    name = os.environ.get(ENV_FILE_VARIABLE)
    if not name:
        return Settings()
    if not Path(name).is_file():
        raise FileNotFoundError(f"{ENV_FILE_VARIABLE}={name}: no such file")
    return Settings(_env_file=name)
