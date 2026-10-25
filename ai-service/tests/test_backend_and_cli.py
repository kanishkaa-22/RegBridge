"""The HTTP client and the CLI against a mocked backend (respx): paging, headers, errors, dry run and submit."""
import json

import httpx
import pytest
import respx

from regbridge_ai import cli
from regbridge_ai.backend.client import BackendClient, BackendError
from regbridge_ai.retrieve.embedder import HashingEmbedder

BASE = "http://backend.test"
KEY = "rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc"


def page(items, has_next=False):
    return {"items": items, "page": 0, "size": 100, "totalItems": len(items), "totalPages": 1, "hasNext": has_next,
            "sort": ["id,asc"]}


@respx.mock
def test_lists_follow_every_page_and_send_the_service_account():
    route = respx.get(f"{BASE}/api/artifacts").mock(side_effect=[
        httpx.Response(200, json=page([{"id": "a1"}], has_next=True)),
        httpx.Response(200, json=page([{"id": "a2"}])),
    ])
    with BackendClient(BASE, KEY) as client:
        assert [a["id"] for a in client.artifacts()] == ["a1", "a2"]
    first, second = route.calls[0].request, route.calls[1].request
    assert first.headers["X-API-Key"] == KEY and "X-User-Id" not in first.headers
    assert first.url.params["includeBody"] == "true" and first.url.params["size"] == "100"
    assert (first.url.params["page"], second.url.params["page"]) == ("0", "1")


@respx.mock
def test_mappings_cover_every_status_and_not_applicable_uses_the_active_confirmed_filter():
    statuses = []

    def mappings(request):
        statuses.append(request.url.params["status"])
        return httpx.Response(200, json=page([{"status": request.url.params["status"]}]))
    respx.get(f"{BASE}/api/mappings").mock(side_effect=mappings)
    na = respx.get(f"{BASE}/api/applicability").mock(return_value=httpx.Response(200, json=page([])))
    with BackendClient(BASE) as client:
        assert len(client.mappings()) == 3
        client.confirmed_not_applicable()
    assert statuses == ["pending", "approved", "rejected"]
    params = na.calls[0].request.url.params
    assert (params["kind"], params["status"], params["active"]) == ("not_applicable", "confirmed", "true")


@respx.mock
def test_errors_carry_the_problem_details():
    respx.get(f"{BASE}/api/training-examples").mock(return_value=httpx.Response(403, json={
        "type": "urn:regbridge:problem:not-a-service-account", "detail": "only a service account can read"}))
    with BackendClient(BASE, "rbk_not_a_service_key") as client, pytest.raises(BackendError) as error:
        client.training_examples()
    assert error.value.status == 403
    assert error.value.problem["type"] == "urn:regbridge:problem:not-a-service-account"
    assert "only a service account can read" in str(error.value)


@respx.mock
def test_submit_returns_status_and_result():
    respx.post(f"{BASE}/api/suggestion-runs").mock(return_value=httpx.Response(200, json={"replayed": True}))
    with BackendClient(BASE, KEY) as client:
        assert client.submit_run({"model": {}}) == (200, {"replayed": True})


# ---------------- CLI (mocked backend serving the seed fixture, hashing embedder) ----------------

@pytest.fixture
def backend(seed, monkeypatch):
    monkeypatch.setenv("REGBRIDGE_AI_BACKEND_URL", BASE)
    monkeypatch.setenv("REGBRIDGE_AI_API_KEY", KEY)
    monkeypatch.setenv("REGBRIDGE_AI_COLD_START_THRESHOLD", "0.05")   # the hashing stand-in scores lower than the model
    monkeypatch.setenv("REGBRIDGE_AI_TODAY", "2026-10-17")
    monkeypatch.setattr(cli, "_embedder", lambda settings: HashingEmbedder())
    with respx.mock(assert_all_called=False) as mock:
        current = [r for r in seed["requirements"] if r["current"]]
        mock.get(f"{BASE}/api/requirements").mock(return_value=httpx.Response(200, json=page(current)))
        mock.get(f"{BASE}/api/products").mock(return_value=httpx.Response(200, json=page(seed["products"])))
        mock.get(f"{BASE}/api/artifacts").mock(return_value=httpx.Response(200, json=page(seed["artifacts"])))
        mock.get(f"{BASE}/api/mappings").mock(side_effect=lambda request: httpx.Response(200, json=page(
            [m for m in seed["mappings"] if m["status"] == request.url.params["status"]])))
        na = [{"requirement": d["requirement"], "product": d["product"]} for d in seed["notApplicable"]]
        mock.get(f"{BASE}/api/applicability").mock(return_value=httpx.Response(200, json=page(na)))
        mock.get(f"{BASE}/api/environment").mock(return_value=httpx.Response(200, json={
            "dataKind": "synthetic", "otherEnvironmentUrl": None, "singleOperator": None, "synthetic": True}))
        yield mock


def test_dry_run_prints_suggestions_and_submits_nothing(backend, capsys):
    post = backend.post(f"{BASE}/api/suggestion-runs")
    assert cli.main(["suggest", "--dry-run"]) == 0
    out = capsys.readouterr().out
    assert "regbridge-ranker 0+cold.hashing.f1 on 2026-10-17 (India)" in out and "0 new suggestions" not in out
    assert "Dry run: nothing submitted." in out
    assert not post.called


def test_include_existing_shows_the_seed_conflict_flag(backend, capsys):
    assert cli.main(["suggest", "--include-existing", "--product", "SYN-CGL"]) == 0
    out = capsys.readouterr().out
    line = next(l for l in out.splitlines() if l.startswith("Regulation 11(3)") and "CGL-G02" in l)
    assert "[pending]" in line and "number_mismatch: 15 days vs 14 days" in line
    assert "SYN-CVP" not in out


@pytest.mark.parametrize("command", [["suggest"], ["suggest", "--dry-run"], ["train"], ["evaluate"]])
def test_every_backend_command_needs_the_api_key(backend, capsys, monkeypatch, command):
    monkeypatch.delenv("REGBRIDGE_AI_API_KEY", raising=False)
    assert cli.main(command) == 2
    assert "REGBRIDGE_AI_API_KEY is not set" in capsys.readouterr().err


def test_a_local_env_file_never_leaks_into_the_tests(monkeypatch, tmp_path):
    monkeypatch.chdir(tmp_path)
    (tmp_path / ".env").write_text("REGBRIDGE_AI_API_KEY=from-a-local-file\n", encoding="utf-8")
    assert cli.Settings().api_key is None


def test_the_api_key_is_never_printed(monkeypatch):
    monkeypatch.setenv("REGBRIDGE_AI_API_KEY", KEY)
    settings = cli.Settings()
    assert KEY not in repr(settings) and KEY not in str(settings.api_key)
    assert settings.api_key.get_secret_value() == KEY


def test_submit_posts_the_run_as_the_service_account(backend, capsys, monkeypatch):
    monkeypatch.setenv("REGBRIDGE_AI_API_KEY", KEY)
    bodies = []

    def accept(request):
        bodies.append(json.loads(request.content))
        assert request.headers["X-API-Key"] == KEY
        n = len(bodies[-1]["suggestions"])
        return httpx.Response(201, json={"run": {"id": "r1", "counts": {"submitted": n, "created": n, "skipped": 0},
                                                 "skippedByReason": {}},
                                         "items": [{"index": i, "result": "created"} for i in range(n)],
                                         "replayed": False})
    backend.post(f"{BASE}/api/suggestion-runs").mock(side_effect=accept)
    assert cli.main(["suggest"]) == 0
    assert len(bodies) == 1 and bodies[0]["idempotencyKey"].startswith("run-")
    assert bodies[0]["model"]["name"] == "regbridge-ranker"
    assert "run r1: HTTP 201" in capsys.readouterr().out


def test_explain_prints_features_flags_and_rationale(backend, capsys, seed):
    req = next(r["id"] for r in seed["requirements"] if r["section"] == "Regulation 11(3)" and r["current"])
    art = next(a["id"] for a in seed["artifacts"] if a["code"] == "CGL-G02")
    assert cli.main(["explain", req, art]) == 0
    out = capsys.readouterr().out
    assert "(existing: pending)" in out and "qty_conflict" in out
    assert "number_mismatch: 15 days vs 14 days" in out and "rationale:" in out


# ---------------- one configuration per environment (synthetic / real) ----------------

def test_the_env_file_is_chosen_by_name_and_each_environment_has_its_own_models(monkeypatch, tmp_path):
    real = tmp_path / ".env.real"
    real.write_text("REGBRIDGE_AI_DATA_KIND=real" + chr(10) + "REGBRIDGE_AI_BACKEND_URL=http://localhost:8081" + chr(10),
                    encoding="utf-8")
    monkeypatch.setenv("REGBRIDGE_AI_ENV_FILE", str(real))
    settings = cli.load_settings()
    assert (settings.data_kind, settings.backend_url) == ("real", "http://localhost:8081")
    assert settings.model_dir.as_posix() == "models/real"


def test_without_an_env_file_it_is_synthetic_and_an_explicit_model_dir_wins(monkeypatch):
    assert cli.load_settings().model_dir.as_posix() == "models/synthetic"
    monkeypatch.setenv("REGBRIDGE_AI_MODEL_DIR", "elsewhere")
    assert cli.load_settings().model_dir.as_posix() == "elsewhere"


def test_a_named_env_file_that_is_missing_stops_the_cli(monkeypatch, capsys, tmp_path):
    monkeypatch.setenv("REGBRIDGE_AI_ENV_FILE", str(tmp_path / ".env.reel"))
    assert cli.main(["models"]) == 2
    assert ".env.reel: no such file" in capsys.readouterr().err


def test_a_real_configuration_refuses_a_synthetic_backend_before_reading_anything(backend, capsys, monkeypatch):
    monkeypatch.setenv("REGBRIDGE_AI_DATA_KIND", "real")
    assert cli.main(["suggest", "--dry-run"]) == 3
    err = capsys.readouterr().err
    assert "refused: this configuration is for the real environment" in err
    assert "is the synthetic environment" in err and "REGBRIDGE_AI_ENV_FILE=.env.synthetic" in err
    assert not backend.routes[0].called   # /api/requirements: nothing read


def test_a_synthetic_configuration_runs_against_the_synthetic_backend(backend, capsys):
    assert cli.main(["suggest", "--dry-run"]) == 0
    assert backend.routes[-1].called      # /api/environment, asked first

