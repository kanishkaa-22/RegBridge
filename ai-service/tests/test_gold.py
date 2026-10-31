"""The gold evaluation: its metrics on hand-worked cases, the gold demo world, and the evaluation and command on a
small part of that world (hashing embedder, no network). SYNTHETIC throughout."""
import importlib.util
import json
import sys
from collections import Counter
from pathlib import Path

import pytest

from regbridge_ai import cli
from regbridge_ai import simulate as sim
from regbridge_ai.learn import gold
from regbridge_ai.retrieve.embedder import HashingEmbedder

DEMO = Path(__file__).resolve().parents[2] / "docs" / "synthetic-data"


@pytest.fixture(scope="module")
def gold_world() -> dict:
    return json.loads((DEMO / "learning-demo-gold.json").read_text(encoding="utf-8"))


def small(world: dict, products=("DEMO-MPC", "DEMO-HLT", "DEMO-CGL")) -> dict:
    keep = {p["id"] for p in world["products"] if p["code"] in products}
    arts = [a for a in world["artifacts"] if a["productId"] in keep]
    ids = {a["id"] for a in arts}
    return {**world, "products": [p for p in world["products"] if p["id"] in keep], "artifacts": arts,
            "answers": [a for a in world["answers"] if a["artifactId"] in ids],
            "notApplicable": [n for n in world["notApplicable"] if n["productId"] in keep]}


# ---------------- the metrics ----------------

def test_precision_at_k_counts_hits_in_the_first_k_over_k():
    ranked = ["a", "b", "c", "d", "e"]
    assert gold.precision_at_k(ranked, {"a"}, 1) == 1.0
    assert gold.precision_at_k(ranked, {"b"}, 1) == 0.0
    assert gold.precision_at_k(ranked, {"a", "c"}, 3) == pytest.approx(2 / 3)
    assert gold.precision_at_k(["a"], {"a"}, 3) == pytest.approx(1 / 3)      # missing places count as wrong


def test_recall_at_k_counts_hits_over_every_correct_item():
    ranked = ["a", "b", "c", "d", "e", "f"]
    assert gold.recall_at_k(ranked, {"a", "f"}, 5) == 0.5                   # f is ranked 6th
    assert gold.recall_at_k(ranked, {"a", "x"}, 5) == 0.5                   # x was never retrieved
    assert gold.recall_at_k(ranked, {"c"}, 5) == 1.0
    with pytest.raises(ValueError):
        gold.recall_at_k(ranked, set(), 5)


def test_split_share_puts_the_split_value_in_the_upper_band():
    high, low = gold.split_share([0.9, 0.8, 0.79, 0.2], [True, False, True, False], 0.8)
    assert (high.approved, high.total, low.approved, low.total) == (1, 2, 1, 2)
    assert high.text() == "50.0% (1 of 2)" and gold.Share().text() == "- (none)"


# ---------------- the gold world ----------------

def test_the_gold_world_is_the_generators_output_and_keeps_the_simulation_world(gold_world):
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("learning_demo", DEMO / "learning_demo.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    assert module.build(seed=gold_world["seed"], multi=True) == gold_world
    hard = json.loads((DEMO / "learning-demo.json").read_text(encoding="utf-8"))
    assert "multi" not in hard and gold_world["multi"] is True
    # the gold world is the simulation's world plus D5 / D6: nothing in it changed or went missing
    assert gold_world["requirements"] == hard["requirements"]
    assert all(a in gold_world["artifacts"] for a in hard["artifacts"])
    assert all(a in gold_world["answers"] for a in hard["answers"])


def test_the_gold_world_has_cells_with_several_right_artifacts_and_near_copies(gold_world):
    product_of = {a["id"]: a["productId"] for a in gold_world["artifacts"]}
    correct = Counter((a["requirementId"], product_of[a["artifactId"]]) for a in gold_world["answers"]
                      if a["label"] == "correct")
    assert max(correct.values()) == 2 and sum(n == 2 for n in correct.values()) > 50
    codes = {a["code"].rsplit("-", 1)[-1] for a in gold_world["artifacts"]}
    assert {"CIS", "PRC"} <= codes
    near = [a for a in gold_world["artifacts"] if a["code"].endswith("-PRC")]
    assert any("policies only:" in a["body"] for a in near)
    pairs = [(a["requirementId"], a["artifactId"]) for a in gold_world["answers"]]
    assert len(pairs) == len(set(pairs))


# ---------------- the evaluation and the command ----------------

def test_every_model_version_is_scored_on_held_out_families_only(gold_world, tmp_path):
    w = small(gold_world)
    report = gold.evaluate(w, HashingEmbedder(), sim.Params(rounds=2, budget=40, seed=3), tmp_path / "models")
    assert [r.round for r in report.rounds] == [0, 1, 2]
    assert report.scores[0].status == "cold start" and len(report.scores) == 1 + len(report.entries)
    assert report.families == len(sim.split_families(w, 0.2, 3)) and report.queries > 0
    assert report.multi_answer_queries > 0
    for s in report.scores:
        assert 0 <= s.precision_at_1 <= 1 and 0 <= s.precision_at_3 <= 1 and 0 <= s.recall_at_5 <= 1
        assert s.above_threshold.total + s.below_threshold.total > 0
    table = "\n".join(gold.lines(report))
    assert "| version | status | trained | P@1 | P@3 | R@5 |" in table and "Champion against challengers" in table
    with pytest.raises(ValueError):
        gold.evaluate({**w, "synthetic": False}, HashingEmbedder(), sim.Params(rounds=1), tmp_path / "other")


def test_evaluate_gold_needs_no_backend_and_refuses_real_data(gold_world, tmp_path, monkeypatch, capsys):
    monkeypatch.setattr(cli, "_embedder", lambda settings: HashingEmbedder())
    monkeypatch.delenv("REGBRIDGE_AI_API_KEY", raising=False)
    path = tmp_path / "small.json"
    path.write_text(json.dumps(small(gold_world)), encoding="utf-8")
    assert cli.main(["evaluate", "--gold", "--world", str(path), "--rounds", "1", "--budget", "20"]) == 0
    out = capsys.readouterr().out
    assert out.startswith(sim.BANNER) and "round 1:" in out and "approved, shown, confidence >= 0.8" in out
    assert cli.main(["evaluate", "--gold", "--world", str(path), "--band", "1.5"]) == 2
    real = tmp_path / "real.json"
    real.write_text(json.dumps({**small(gold_world), "synthetic": False}), encoding="utf-8")
    assert cli.main(["evaluate", "--gold", "--world", str(real)]) == 3
    assert "only runs on a SYNTHETIC" in capsys.readouterr().err
