"""The learning-demo world, the in-memory backend and the simulation (hashing embedder, small world, no network)."""
import importlib.util
import json
import sys
from pathlib import Path

import pytest

from regbridge_ai import cli
from regbridge_ai import simulate as sim
from regbridge_ai.backend.memory import MemoryBackend
from regbridge_ai.catalog import Catalog
from regbridge_ai.learn.dataset import build_dataset
from regbridge_ai.retrieve.embedder import HashingEmbedder

DEMO = Path(__file__).resolve().parents[2] / "docs" / "synthetic-data"
MARK = "[SYNTHETIC LEARNING DEMO] "


@pytest.fixture(scope="module")
def world() -> dict:
    return json.loads((DEMO / "learning-demo.json").read_text(encoding="utf-8"))


def small(world: dict, products=("DEMO-MPC", "DEMO-HLT", "DEMO-CGL")) -> dict:
    """Three products of different lines, every requirement: fast enough for a test, still with scope cases."""
    keep = {p["id"] for p in world["products"] if p["code"] in products}
    arts = [a for a in world["artifacts"] if a["productId"] in keep]
    ids = {a["id"] for a in arts}
    return {**world, "products": [p for p in world["products"] if p["id"] in keep], "artifacts": arts,
            "answers": [a for a in world["answers"] if a["artifactId"] in ids],
            "notApplicable": [n for n in world["notApplicable"] if n["productId"] in keep]}


# ---------------- the demo world ----------------

def test_the_demo_world_is_marked_synthetic_everywhere(world):
    assert world["synthetic"] is True and "never load into a database" in world["comment"]
    assert all(r["verbatimText"].startswith(MARK) and r["synthetic"] for r in world["requirements"])
    assert all(a["body"].startswith(MARK) and a["synthetic"] for a in world["artifacts"])
    assert all(p["synthetic"] for p in world["products"])


def test_the_demo_world_is_regenerated_exactly_by_its_generator(world):
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("learning_demo", DEMO / "learning_demo.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    assert module.build(seed=world["seed"]) == world


def test_answers_are_consistent(world):
    reqs = {r["id"]: r for r in world["requirements"]}
    arts = {a["id"]: a for a in world["artifacts"]}
    labels = {a["label"] for a in world["answers"]}
    assert labels == {"correct", "conflict"}
    assert all(reqs[a["requirementId"]]["current"] and a["artifactId"] in arts for a in world["answers"])
    na = {(n["requirementId"], n["productId"]) for n in world["notApplicable"]}
    assert not any((a["requirementId"], arts[a["artifactId"]]["productId"]) in na for a in world["answers"])
    families = {}
    for r in world["requirements"]:
        families.setdefault(r["familyId"], []).append(r["current"])
    assert len(families) == 60 and all(v.count(True) == 1 for v in families.values())


# ---------------- the in-memory backend ----------------

def test_memory_backend_hides_held_out_families_and_applies_the_skip_rules(world):
    hidden = {world["requirements"][0]["familyId"]}
    backend = MemoryBackend(world, hidden)
    assert all(r["familyId"] not in hidden for r in backend.requirements())
    na = world["notApplicable"][0]
    art = next(a for a in world["artifacts"] if a["productId"] == na["productId"])
    other = next(r for r in backend.requirements() if r["id"] != na["requirementId"])
    backend.record_not_applicable(na["requirementId"], na["productId"])
    body = {"model": {"name": "regbridge-ranker", "version": "0+cold.hashing.f1"}, "suggestions": [
        {"requirementId": other["id"], "artifactId": art["id"], "confidence": 0.7, "rationale": "r"},
        {"requirementId": other["id"], "artifactId": art["id"], "confidence": 0.7, "rationale": "again"},
        {"requirementId": na["requirementId"], "artifactId": art["id"], "confidence": 0.6, "rationale": "r"}]}
    status, result = backend.submit_run(body)
    assert status == 201 and [i["result"] for i in result["items"]] == ["created", "skipped", "skipped"]
    assert [i.get("reason") for i in result["items"][1:]] == ["pair_exists", "not_applicable"]
    mid = result["items"][0]["mappingId"]
    backend.decide(mid, "approved", "2026-11-02T00:00:00Z")
    with pytest.raises(AssertionError):
        backend.decide(mid, "rejected", "2026-11-02T00:00:01Z")       # decisions are final
    example = backend.training_examples()[0]
    assert example["status"] == "approved" and example["suggestion"]["modelVersion"] == "0+cold.hashing.f1"
    catalog = Catalog.build(backend.requirements(), backend.products(), backend.artifacts(), backend.mappings(),
                            backend.confirmed_not_applicable(), sim.TODAY)
    data, _ = build_dataset(backend.training_examples(), backend.training_not_applicable(), catalog, HashingEmbedder())
    assert data.counts["total"] == 1


# ---------------- the simulation ----------------

def test_simulation_rounds_are_deterministic_and_never_review_held_out_families(world):
    w = small(world)
    params = sim.Params(rounds=2, budget=40, seed=3)
    first = sim.run(w, HashingEmbedder(), params)
    again = sim.run(w, HashingEmbedder(), params)
    assert first == again
    assert [r.round for r in first] == [0, 1, 2] and first[0].event == "cold start" and first[0].decisions == 0
    assert first[2].decisions >= first[1].decisions > 0
    hidden = sim.split_families(w, params.held_out, params.seed)
    assert len(hidden) == 12                                              # 20% of 60 families
    backend = MemoryBackend(w, hidden)
    assert not {r["familyId"] for r in backend.requirements()} & hidden


def test_reviewer_follows_the_answers_and_records_scope(world):
    w = small(world)
    backend = MemoryBackend(w, set())
    answers = sim.Answers(w)
    na = w["notApplicable"][0]
    art = next(a for a in w["artifacts"] if a["productId"] == na["productId"])
    correct = w["answers"][0]
    body = {"model": {"name": "regbridge-ranker", "version": "v"}, "suggestions": [
        {"requirementId": na["requirementId"], "artifactId": art["id"], "confidence": 0.5, "rationale": "r"},
        {"requirementId": correct["requirementId"], "artifactId": correct["artifactId"], "confidence": 0.5,
         "rationale": "r"}]}
    backend.submit_run(body)
    sim._review(backend, answers, sim.Params(noise=0.0, budget=10), __import__("random").Random(1), 1)
    statuses = {e["requirement"]["id"]: e["status"] for e in backend.training_examples()}
    assert statuses[na["requirementId"]] == "rejected"
    assert (na["requirementId"], na["productId"]) in backend.not_applicable
    assert statuses[correct["requirementId"]] == ("approved" if correct["label"] == "correct" else "rejected")


def test_simulate_command_writes_marked_reports_and_refuses_real_data(world, tmp_path, monkeypatch, capsys):
    monkeypatch.setattr(cli, "_embedder", lambda settings: HashingEmbedder())
    path = tmp_path / "small.json"
    path.write_text(json.dumps(small(world)), encoding="utf-8")
    assert cli.main(["simulate", "--world", str(path), "--rounds", "1", "--budget", "20",
                     "--out", str(tmp_path / "out")]) == 0
    out = capsys.readouterr().out
    assert out.startswith(sim.BANNER)
    report = (tmp_path / "out" / "simulation.md").read_text(encoding="utf-8")
    assert sim.BANNER in report and "| uncertainty | 1 |" in report
    assert (tmp_path / "out" / "simulation.csv").read_text(encoding="utf-8").startswith("design,strategy,round,")
    real = tmp_path / "real.json"
    real.write_text(json.dumps({**small(world), "synthetic": False}), encoding="utf-8")
    assert cli.main(["simulate", "--world", str(real)]) == 3
    assert "only runs on the SYNTHETIC" in capsys.readouterr().err
