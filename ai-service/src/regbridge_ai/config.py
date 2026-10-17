"""Settings from REGBRIDGE_AI_* environment variables (or a git-ignored .env file)."""
import datetime as dt
from pathlib import Path

from pydantic import SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="REGBRIDGE_AI_", env_file=".env", extra="ignore")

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

    # learning
    model_dir: Path = Path("models")
    recipe: str = "anchored"             # anchored (cold start + corrections, the fix) or lr (the first design)
    audit_share: float = 0.2             # random audit sample per run; promotion is judged on its decisions only
    target_precision: float = 0.8
    exploration_share: float = 0.1
    exploration_max: int = 10
    min_labels: int = 30
    min_per_class: int = 8
    promotion_min_gain: float = 0.01
    seed: int = 42
