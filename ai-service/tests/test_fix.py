"""The fix found by the simulation (pre-registered 2026-10-17): A the audit sample, B prior-anchored training; and the
harder demo world (D1-D4) with its paraphrase regex."""
import importlib.util
import json
import math
import sys
from pathlib import Path

import numpy as np
import pytest

from regbridge_ai import simulate as sim
from regbridge_ai.backend.memory import MemoryBackend
from regbridge_ai.learn.active import AUDIT_FLAG, pick_audit
from regbridge_ai.learn.dataset import build_dataset
from regbridge_ai.learn.loop import LoopConfig, train_and_decide
from regbridge_ai.learn.train import fit_anchored, train_challenger
from regbridge_ai.rank.cold_start import cold_start_model
from regbridge_ai.rank.features import FeatureBuilder
from regbridge_ai.retrieve.embedder import HashingEmbedder
from regbridge_ai.suggest import suggest

from test_learning import labelled, na_examples

DEMO = Path(__file__).resolve().parents[2] / "docs" / "synthetic-data"


def demo_module():
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("learning_demo", DEMO / "learning_demo.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


# ---------------- B: prior-anchored training ----------------

def test_anchored_model_is_the_cold_start_when_the_prior_is_overwhelming(seed, seed_catalog):
    data, _ = build_dataset(labelled(seed), na_examples(seed), seed_catalog, HashingEmbedder())
    cold = cold_start_model("hashing", 0.5)
    mean, scale, coef, intercept = fit_anchored(data.x, data.y, cold, strength=1e9)
    logits = intercept + ((data.x - mean) / scale) @ coef
    cold_logits = np.array([cold.logit(x) for x in data.x])
    # only the bias b is free: the model is the cold start shifted by a constant
    assert np.allclose(logits - cold_logits, (logits - cold_logits)[0], atol=1e-6)


def test_anchored_corrections_are_folded_exactly_into_one_linear_model(seed, seed_catalog):
    data, _ = build_dataset(labelled(seed), na_examples(seed), seed_catalog, HashingEmbedder())
    cold = cold_start_model("hashing", 0.5)
    m = train_challenger(data, 1, "hashing", 0.8, recipe="anchored", anchor=cold).model
    assert m.recipe == "anchored" and m.version == "1+anchored.hashing.f1"
    x = data.x[3]
    assert math.isclose(m.logit(x), m.intercept + sum(m.contributions(x).values()))
    again = train_challenger(data, 1, "hashing", 0.8, recipe="anchored", anchor=cold).model
    assert again.to_json() == m.to_json()


def test_trained_on_the_uncertain_slice_the_anchored_model_does_not_drift_below_the_cold_start(seed, seed_catalog):
    """What went wrong in the first simulation: labels only from pairs near p = 0.5. Trained on such a slice, the
    anchored model must still rank the full set about as well as the cold start or better. (It is NOT guaranteed to
    beat plain lr: on this small set lr does better, AP 0.991 vs 0.932; the simulation decides which design to use.)"""
    from sklearn.metrics import average_precision_score
    data, _ = build_dataset(labelled(seed), na_examples(seed), seed_catalog, HashingEmbedder())
    cold = cold_start_model("hashing", 0.5)
    p_cold = np.array([cold.probability(x) for x in data.x])
    uncertain = np.zeros(len(data.y), dtype=bool)
    uncertain[np.argsort(np.abs(p_cold - 0.5))[:30]] = True
    slice_ = data.subset(uncertain)
    assert 0 < slice_.y.sum() < len(slice_.y)
    anchored = train_challenger(slice_, 1, "hashing", 0.8, recipe="anchored", anchor=cold).model
    lr = train_challenger(slice_, 2, "hashing", 0.8, recipe="lr").model
    ap = {name: average_precision_score(data.y, [m.probability(x) for x in data.x])
          for name, m in (("anchored", anchored), ("lr", lr), ("cold", cold))}
    assert ap["anchored"] >= ap["cold"] - 0.05


# ---------------- A: the audit sample ----------------

def test_audit_sample_is_uniform_twenty_percent_rounded_up_and_deterministic():
    picks = pick_audit(12, 0.2, "s")
    assert len(picks) == 3 and picks == sorted(set(picks)) and all(0 <= i < 12 for i in picks)
    assert picks == pick_audit(12, 0.2, "s") and picks != pick_audit(12, 0.2, "other")
    assert pick_audit(0, 0.2, "s") == [] and pick_audit(12, 0.0, "s") == []
    assert len(pick_audit(1, 0.2, "s")) == 1


def test_audit_flag_comes_first_and_marks_a_fifth_of_the_new_suggestions(seed_catalog):
    builder = FeatureBuilder(seed_catalog, HashingEmbedder())
    shown = suggest(seed_catalog, builder, cold_start_model("hashing", 0.05), 3, 20, audit_share=0.2, seed=1)
    audited = [s for s in shown if AUDIT_FLAG in s.flags]
    assert len(audited) == math.ceil(0.2 * len(shown))
    assert all(s.flags[0] == AUDIT_FLAG and len(s.flags) <= 5 for s in audited)


def test_promotion_is_judged_on_audit_decisions_only(seed, seed_catalog):
    examples = labelled(seed)
    for e in examples[::3]:
        e["flags"] = [AUDIT_FLAG]
    data, _ = build_dataset(examples, na_examples(seed), seed_catalog, HashingEmbedder())
    assert data.counts["audit"] == int(data.audit.sum()) > 0
    cold = cold_start_model("hashing", 0.5)
    audit = train_and_decide(data, cold, cold, 1, "hashing", LoopConfig(min_labels=5, min_per_class=2))
    everything = train_and_decide(data, cold, cold, 1, "hashing", LoopConfig(audit_promotion=False, recipe="lr"))
    assert audit.evaluation_rows["kind"] == "audit" and audit.evaluation_rows["total"] == data.counts["audit"]
    assert audit.challenger.metrics["n"] == data.counts["audit"]
    assert everything.evaluation_rows["total"] == data.counts["total"]
    assert everything.challenger.model.recipe == "lr"


def test_reviewers_decide_audit_items_first(seed):
    world = json.loads((DEMO / "learning-demo.json").read_text(encoding="utf-8"))
    backend = MemoryBackend(world, set())
    reqs = [r for r in backend.requirements()][:6]
    art = world["artifacts"][0]
    body = {"model": {"name": "regbridge-ranker", "version": "v"}, "suggestions": [
        {"requirementId": r["id"], "artifactId": art["id"], "confidence": 0.5 if i < 5 else 0.99,
         "rationale": "r", **({"flags": [AUDIT_FLAG]} if i == 5 else {})} for i, r in enumerate(reqs)]}
    backend.submit_run(body)
    sim._review(backend, sim.Answers(world), sim.Params(budget=1, noise=0.0), __import__("random").Random(1), 1)
    decided = [e for e in backend.training_examples()]
    assert len(decided) == 1 and decided[0]["flags"] == [AUDIT_FLAG]   # despite p = 0.99, far from 0.5


# ---------------- the harder world ----------------

@pytest.mark.parametrize("text, expected", [
    ("Acknowledge every complaint", "Confirm receipt of every dissatisfaction case"),
    ("Resolve within 14 days", "Close within 14 days"),
    ("refunded within 7 days", "repaid within 7 days"),
    ("The surveyor submits", "The loss assessor submits"),
])
def test_paraphrase_regex_rewrites_whole_words(text, expected):
    assert demo_module().paraphrase(text) == expected


@pytest.mark.parametrize("text", ["Unacknowledged items", "resolvent", "presurveyor", "the premiums table", "interests"])
def test_paraphrase_regex_leaves_other_words_alone(text):
    assert demo_module().paraphrase(text) == text


def test_hard_world_has_decoys_traps_and_more_conflicts_and_the_easy_world_is_unchanged():
    d = demo_module()
    hard, easy = d.build(7), d.build(7, hard=False)
    assert hard["hard"] is True and easy["hard"] is False
    codes = {a["code"] for a in hard["artifacts"]}
    assert {"MPC-GRID", "MPC-TRP1"} <= codes and not {"MPC-GRID", "MPC-TRP1"} & {a["code"] for a in easy["artifacts"]}
    answered = {a["artifactId"] for a in hard["answers"]}
    decoys = [a for a in hard["artifacts"] if a["code"].endswith("D") or "-TRP" in a["code"]]
    assert len(decoys) == 8 * (12 + 5) and not any(a["id"] in answered for a in decoys)   # always distractors
    def share(w):
        return sum(a["label"] == "conflict" for a in w["answers"]) / len(w["answers"])
    assert share(hard) > share(easy)
    assert json.loads((DEMO / "learning-demo.json").read_text(encoding="utf-8")) == hard


# ---------------- follow-up 1: the conflict rule uses the cold-start relevance ----------------

def test_a_strict_champion_still_shows_conflicts_when_relevance_comes_from_the_cold_start(seed_catalog):
    builder = FeatureBuilder(seed_catalog, HashingEmbedder())
    req = next(r for r in seed_catalog.requirements if r.section == "Regulation 11(1)")
    art = next(a for a in seed_catalog.artifacts if a.code == "CGL-G02")
    prod = next(p for p in seed_catalog.products if p.id == art.product_id)
    c = builder.pair(req, prod, art)
    assert c.existing is None and c.quantities.conflicts
    cold = cold_start_model("hashing", 0.5)
    without = cold.probability(builder.vector(c) * [0 if f == "qty_conflict" else 1 for f in cold.features])
    relevance = cold_start_model("hashing", without - 0.001)        # the pair is just relevant enough
    strict = cold_start_model("hashing", 0.999)                     # a champion that shows almost nothing

    def shown(**kwargs):
        return [s for s in suggest(seed_catalog, builder, strict, 3, 20, **kwargs)
                if s.candidate.requirement.id == req.id and s.candidate.artifact.id == art.id]

    assert shown() == []                                           # the old rule: the champion hides the conflict
    found = shown(conflict_relevance=relevance)
    assert len(found) == 1 and found[0].reason == "conflict"
    assert found[0].probability == strict.probability(builder.vector(c))   # confidence stays the champion's
