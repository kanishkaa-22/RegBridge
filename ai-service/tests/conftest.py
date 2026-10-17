"""Test setup: no network (any socket connect fails the test), the model hub offline, and the seed fixture."""
import datetime as dt
import json
import os
import socket
from pathlib import Path

import pytest

os.environ["HF_HUB_OFFLINE"] = "1"   # before anything imports huggingface_hub

from regbridge_ai.catalog import Catalog  # noqa: E402

FIXTURES = Path(__file__).parent / "fixtures"
TODAY = dt.date(2026, 10, 17)


class NetworkDisabled(RuntimeError):
    pass


@pytest.fixture(autouse=True)
def no_network(monkeypatch):
    def refuse(*args, **kwargs):
        raise NetworkDisabled("tests must not use the network (mock the backend with respx)")
    monkeypatch.setattr(socket.socket, "connect", refuse)
    monkeypatch.setattr(socket, "create_connection", refuse)


@pytest.fixture(scope="session")
def seed() -> dict:
    """The synthetic seed in API shapes (scripts/export_seed_fixture.py)."""
    return json.loads((FIXTURES / "seed_snapshot.json").read_text(encoding="utf-8"))


@pytest.fixture
def seed_catalog(seed) -> Catalog:
    return Catalog.build(seed["requirements"], seed["products"], seed["artifacts"], seed["mappings"],
                         seed["notApplicable"], TODAY)
