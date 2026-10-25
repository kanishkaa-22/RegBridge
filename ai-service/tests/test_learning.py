"""The learning loop: dataset rules, leakage-free folds, metrics, calibration, promotion, registry, exploration, and
the train / evaluate / models commands. Labelled decisions are built from the seed fixture (hashing embedder)."""
import json
import math

import httpx
import numpy as np
import pytest
import respx

from regbridge_ai import cli
from regbridge_ai.learn.active import EXPLORATION_FLOOR, pick_exploration
from regbridge_ai.learn.dataset import MixedDataKindError, build_dataset
from regbridge_ai.learn.evaluate import bootstrap_wins, choose_threshold, ece, group_folds, metrics
from regbridge_ai.learn.promote import decide
from regbridge_ai.learn.registry import DataKindMismatch, Registry, check_data_kind
from regbridge_ai.learn.train import ISOTONIC_FROM, calibrated, evaluate_champion, train_challenger
from regbridge_ai.rank.cold_start import cold_start_model
from regbridge_ai.rank.features import FeatureBuilder
from regbridge_ai.retrieve.embedder import HashingEmbedder
from regbridge_ai.suggest import suggest

BASE = "http://backend.test"
KEY = "rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc"


# ---------------- labelled decisions from the seed ----------------

def family_ids(seed) -> dict[str, str]:
    """Every wording of a requirement belongs to the family of its first (superseded) wording."""
    first = {}
    for r in seed["requirements"]:
        key = (r["regulationCitation"], r["section"])
        if not r["current"] or key not in first:
            first[key] = r["id"]
    return {r["id"]: first[(r["regulationCitation"], r["section"])] for r in seed["requirements"]}


def example(seed, requirement_id, artifact_id, status, day, synthetic=True, model_version="0.1", flags=()):
    r = next(x for x in seed["requirements"] if x["id"] == requirement_id)
    a = next(x for x in seed["artifacts"] if x["id"] == artifact_id)
    p = next(x for x in seed["products"] if x["id"] == a["productId"])
    return {"mappingId": f"m-{requirement_id[:8]}-{artifact_id[:8]}", "status": status,
            "decidedAt": f"2026-09-{day:02d}T05:30:00Z", "origin": "ai_suggested", "confidence": 0.7,
            "comment": None if status == "approved" else "Does not address it.", "flags": list(flags),
            "carriedForwardFrom": None,
            "suggestion": {"runId": "run-1", "model": "regbridge-ranker", "modelVersion": model_version},
            "requirement": {"id": r["id"], "familyId": family_ids(seed)[r["id"]], "regulationId": r["regulationId"],
                            "citation": r["regulationCitation"], "section": r["section"],
                            "verbatimText": r["verbatimText"], "current": r["current"]},
            "artifact": {"id": a["id"], "productId": a["productId"], "productCode": a["productCode"],
                         "lineOfBusiness": p["lineOfBusiness"], "type": a["type"], "code": a["code"],
                         "version": a["version"], "title": a["title"], "body": a["body"],
                         "attributes": a["attributes"], "effectiveDate": a["effectiveDate"],
                         "expirationDate": a["expirationDate"]},
            "synthetic": synthetic}


def labelled(seed) -> list[dict]:
    """The seed's AI pairs as approved (except the scope rejection), and per pair two other artifacts of the same
    product as rejected: ~60 decisions in 10 requirement families."""
    examples, day = [], 1
    for m in seed["mappings"]:
        status = "rejected" if m["status"] == "rejected" else "approved"
        examples.append(example(seed, m["requirement"]["id"], m["artifact"]["id"], status, 1 + day % 28))
        art = next(a for a in seed["artifacts"] if a["id"] == m["artifact"]["id"])
        others = [a for a in seed["artifacts"] if a["productId"] == art["productId"] and a["code"] != art["code"]
                  and a["expirationDate"] is None]
        for other in others[day % 5:day % 5 + 2]:
            examples.append(example(seed, m["requirement"]["id"], other["id"], "rejected", 1 + day % 28))
        day += 1
    return list({e["mappingId"]: e for e in examples}.values())


def na_examples(seed) -> list[dict]:
    products = {p["id"]: p for p in seed["products"]}
    reqs = {r["id"]: r for r in seed["requirements"]}
    return [{"decisionId": d["id"], "decidedAt": "2026-09-22T05:30:00Z", "reason": d["reason"], "withdrawn": False,
             "requirement": {"id": d["requirement"]["id"], "familyId": d["requirement"]["id"],
                             "section": reqs[d["requirement"]["id"]]["section"],
                             "verbatimText": reqs[d["requirement"]["id"]]["verbatimText"]},
             "product": {"id": d["product"]["id"], "code": products[d["product"]["id"]]["code"],
                         "lineOfBusiness": products[d["product"]["id"]]["lineOfBusiness"]}, "synthetic": True}
            for d in seed["notApplicable"]]


@pytest.fixture
def data(seed, seed_catalog):
    dataset, _ = build_dataset(labelled(seed), na_examples(seed), seed_catalog, HashingEmbedder())
    return dataset


# ---------------- dataset ----------------

def test_dataset_labels_groups_and_the_not_applicable_rule(seed, seed_catalog, data):
    counts = data.counts
    # rejections in a not-applicable cell (6(1) x SYN-CVP) are about scope, not text: left out
    scope = {(d["requirement"]["id"], d["product"]["id"]) for d in seed["notApplicable"]}
    expected = sum(1 for e in labelled(seed) if e["status"] == "rejected"
                   and (e["requirement"]["id"], e["artifact"]["productId"]) in scope)
    assert counts["left_out_scope"] == expected >= 1
    assert counts["positive"] > 15 and counts["negative"] > 30 and counts["groups"] == 10
    assert data.data_kind == "synthetic" and data.x.shape == (counts["total"], 16)
    old = next(r for r in seed["requirements"] if not r["current"])
    new = next(r for r in seed["requirements"] if r["current"] and r["section"] == old["section"])
    old_rows = [r for r in data.rows if r.candidate.requirement.id == old["id"]]
    new_rows = [r for r in data.rows if r.candidate.requirement.id == new["id"]]
    assert old_rows and new_rows and {r.family_id for r in old_rows + new_rows} == {old["id"]}
    pending = labelled(seed)[:1]
    pending[0]["status"] = "pending"
    assert build_dataset(pending, [], seed_catalog, HashingEmbedder())[0].counts["total"] == 0


def test_a_withdrawn_not_applicable_decision_no_longer_hides_the_rejection(seed, seed_catalog):
    withdrawn = [{**d, "withdrawn": True} for d in na_examples(seed)]
    dataset, _ = build_dataset(labelled(seed), withdrawn, seed_catalog, HashingEmbedder())
    assert dataset.counts["left_out_scope"] == 0


def test_mixed_data_kinds_are_refused(seed, seed_catalog):
    examples = labelled(seed)[:2]
    examples[1] = {**examples[1], "synthetic": False}
    with pytest.raises(MixedDataKindError):
        build_dataset(examples, [], seed_catalog, HashingEmbedder())


def test_folds_never_split_a_requirement_family(data):
    folds = group_folds(data.groups)
    assert len(folds) == 5
    for train, test in folds:
        assert not set(data.groups[train]) & set(data.groups[test])
    assert sorted(np.concatenate([t for _, t in folds]).tolist()) == list(range(len(data.y)))
    assert [t.tolist() for _, t in group_folds(data.groups)] == [t.tolist() for _, t in folds]   # deterministic
    assert group_folds(np.array(["only-one", "only-one"])) == []


# ---------------- metrics ----------------

def test_metrics_by_hand():
    p = np.array([0.9, 0.8, 0.6, 0.4, 0.2])
    y = np.array([1, 0, 1, 1, 0])
    m = metrics(p, y, 0.5)
    assert (m["precision"], m["recall"]) == (round(2 / 3, 4), round(2 / 3, 4))
    assert m["predicted_positive"] == 3 and m["positives"] == 3
    assert m["brier"] == round(np.mean((p - y) ** 2), 4)
    # AP = mean of precision at each positive: 1/1, 2/3, 3/4
    assert m["average_precision"] == round((1 + 2 / 3 + 3 / 4) / 3, 4)
    assert math.isclose(ece(np.array([0.95, 0.95, 0.15]), np.array([1, 0, 0])), (2 * 0.45 + 0.15) / 3)
    assert metrics(np.array([0.7]), np.array([1]), 0.5)["average_precision"] is None   # one class only


def test_threshold_is_the_lowest_that_reaches_the_target_precision():
    p = np.array([0.95, 0.9, 0.7, 0.6, 0.3])
    y = np.array([1, 1, 1, 0, 0])
    # from 0.3: 3/5 = 0.6; from 0.6: 3/4 = 0.75; from 0.7: 3/3 = 1.0 -> 0.7 is the lowest reaching 0.8
    assert choose_threshold(p, y, 0.8) == (0.7, True)
    assert choose_threshold(np.array([0.9, 0.8]), np.array([0, 0]), 0.8) == (0.5, False)   # unreachable


def test_bootstrap_counts_how_often_the_new_model_wins():
    groups = np.repeat(np.arange(10).astype(str), 4)
    y = np.tile([1, 0, 1, 0], 10)
    perfect = y * 0.9 + 0.05
    noisy = np.random.default_rng(1).random(40)
    assert bootstrap_wins(groups, y, perfect, noisy, 50, 7) == 1.0
    assert bootstrap_wins(groups, y, noisy, perfect, 50, 7) == 0.0
    assert bootstrap_wins(groups, y, perfect, noisy, 50, 7) == bootstrap_wins(groups, y, perfect, noisy, 50, 7)


# ---------------- training, calibration, champion ----------------

def test_challenger_is_a_calibrated_linear_model_with_exact_contributions(data):
    first = train_challenger(data, 1, "hashing", 0.8)
    again = train_challenger(data, 1, "hashing", 0.8)
    m = first.model
    assert m.to_json() == again.model.to_json()                              # deterministic
    assert (m.version, m.recipe, m.trained_on) == ("1+lr.hashing.f1", "lr", "synthetic")
    assert m.cutoff == max(r.decided_at for r in data.rows) and m.isotonic is None
    x = data.x[0]
    assert math.isclose(m.logit(x), m.intercept + sum(m.contributions(x).values()))
    probabilities = np.array([m.probability(v) for v in data.x])
    assert ((probabilities > 0) & (probabilities < 1)).all()
    assert len(first.oof_probabilities) == len(data.y) and first.metrics["n"] == len(data.y)
    assert first.metrics["average_precision"] is not None


def test_from_500_labels_calibration_is_isotonic():
    rng = np.random.default_rng(3)
    z = rng.normal(size=ISOTONIC_FROM)
    y = (z + rng.normal(scale=0.5, size=ISOTONIC_FROM) > 0).astype(int)
    p, platt, iso = calibrated(z, y)
    assert platt is None and iso is not None
    assert np.all(np.diff(p[np.argsort(z)]) >= -1e-12)                      # monotone in the logit
    p_small, platt_small, iso_small = calibrated(z[:100], y[:100])
    assert platt_small is not None and iso_small is None


def test_champion_evaluation_cold_and_lr_with_its_cutoff(data):
    cold = evaluate_champion(cold_start_model("hashing", 0.5), data)
    assert len(cold.oof_probabilities) == len(data.y)
    trained = train_challenger(data, 1, "hashing", 0.8).model
    full = evaluate_champion(trained, data)
    early = evaluate_champion(trained.__class__(**{**trained.__dict__, "cutoff": "2000-01-01T00:00:00Z"}), data)
    assert len(set(np.round(early.oof_probabilities, 9))) == 1     # it had no decisions yet: one constant guess
    assert len(set(np.round(full.oof_probabilities, 9))) > 1


# ---------------- promotion ----------------

def decision(counts=None, new=None, old=None, p_new=None, p_old=None):
    groups = np.repeat(np.arange(10).astype(str), 4)
    y = np.tile([1, 0, 1, 0], 10)
    good = {"average_precision": 0.9, "brier": 0.10, "precision": 0.85}
    weak = {"average_precision": 0.6, "brier": 0.20, "precision": 0.70}
    return decide(counts or {"total": 40, "positive": 20, "negative": 20}, new or good, old or weak, groups, y,
                  y * 0.9 + 0.05 if p_new is None else p_new,
                  np.random.default_rng(1).random(40) if p_old is None else p_old, 30, 8, 0.01, 42)


def test_a_clearly_better_challenger_is_promoted():
    d = decision()
    assert d.promote and all(r.startswith("ok: ") for r in d.reasons) and d.win_share == 1.0


def test_promotion_needs_enough_decisions():
    d = decision(counts={"total": 29, "positive": 20, "negative": 9})
    assert not d.promote and d.reasons[0].startswith("not enough decisions")
    assert not decision(counts={"total": 40, "positive": 33, "negative": 7}).promote


def test_each_guard_can_stop_a_promotion():
    worse_ap = decision(new={"average_precision": 0.605, "brier": 0.10, "precision": 0.85})
    assert not worse_ap.promote and any(r.startswith("FAILED: average precision") for r in worse_ap.reasons)
    worse_brier = decision(new={"average_precision": 0.9, "brier": 0.215, "precision": 0.85})
    assert not worse_brier.promote and any(r.startswith("FAILED: Brier") for r in worse_brier.reasons)
    worse_precision = decision(new={"average_precision": 0.9, "brier": 0.10, "precision": 0.67})
    assert not worse_precision.promote
    y = np.tile([1, 0, 1, 0], 10)
    no_wins = decision(p_new=np.random.default_rng(1).random(40), p_old=y * 0.9 + 0.05)
    assert not no_wins.promote and any(r.startswith("FAILED: wins") for r in no_wins.reasons)


# ---------------- registry ----------------

def test_registry_keeps_one_champion_and_retires_the_old_one(tmp_path, data):
    registry = Registry(tmp_path / "models")
    assert registry.champion() is None and registry.next_number() == 1
    m1 = train_challenger(data, 1, "hashing", 0.8).model
    registry.add(m1, {"trained_at": "t", "labels": data.counts, "metrics": {}, "data_kind": "synthetic"}, True)
    m2 = train_challenger(data, 2, "hashing", 0.8).model
    registry.add(m2, {"trained_at": "t", "labels": data.counts, "metrics": {}, "data_kind": "synthetic"}, False)
    assert registry.champion() == m1 and registry.next_number() == 3
    m3 = train_challenger(data, 3, "hashing", 0.8).model
    registry.add(m3, {"trained_at": "t", "labels": data.counts, "metrics": {}, "data_kind": "synthetic"}, True)
    assert [e["status"] for e in registry.entries()] == ["retired", "rejected", "champion"]
    assert registry.champion().version == "3+lr.hashing.f1"


def test_a_model_never_crosses_data_kinds(data):
    model = train_challenger(data, 1, "hashing", 0.8).model
    check_data_kind(model, "synthetic")
    check_data_kind(cold_start_model("hashing", 0.5), "real")              # the cold start has no training data
    with pytest.raises(DataKindMismatch):
        check_data_kind(model, "real")


# ---------------- exploration ----------------

def test_exploration_picks_few_uncertain_candidates_deterministically():
    pool = [(i, p) for i, p in enumerate([0.1, 0.16, 0.3, 0.45, 0.49, 0.6, 0.14, 0.2, 0.35, 0.25])]
    picks = pick_exploration(pool, regular=12, share=0.1, max_count=10, threshold=0.5, seed_text="s")
    assert len(picks) == 2                                                   # ceil(0.1 x 12)
    assert all(EXPLORATION_FLOOR <= pool[i][1] < 0.5 for i in picks)
    assert picks == pick_exploration(pool, 12, 0.1, 10, 0.5, "s")
    assert len(pick_exploration(pool, 200, 0.1, 3, 0.5, "s")) == 3          # capped by max
    assert len(pick_exploration(pool, 200, 0.1, 10, 0.5, "s")) == 7         # only 7 eligible
    assert pick_exploration(pool, 12, 0.0, 10, 0.5, "s") == []
    assert len(pick_exploration(pool, 0, 0.1, 10, 0.5, "s")) == 1          # nothing new to suggest: still 1
    assert pick_exploration([(0, 0.05), (1, 0.6)], 0, 0.1, 10, 0.5, "s") == []   # nobody eligible


def test_exploration_suggestions_are_new_flagged_and_explained(seed_catalog):
    builder = FeatureBuilder(seed_catalog, HashingEmbedder())
    model = cold_start_model("hashing", 0.5)     # the hashing stand-in scores lower than the real model
    shown = suggest(seed_catalog, builder, model, 3, 20, exploration_share=0.1, exploration_max=10, seed=42)
    explored = [s for s in shown if s.reason == "exploration"]
    assert explored and len(explored) <= 10
    for s in explored:
        assert s.flags[0].startswith("exploration: below the usual threshold (confidence ")
        assert s.candidate.existing is None and EXPLORATION_FLOOR <= s.probability < 0.5
        assert s.rationale.startswith("Exploration: shown below the usual threshold")
    again = suggest(seed_catalog, builder, model, 3, 20, exploration_share=0.1, exploration_max=10, seed=42)
    assert [s.candidate.artifact.id for s in again if s.reason == "exploration"] == \
        [s.candidate.artifact.id for s in explored]


# ---------------- commands ----------------

def page(items):
    return {"items": items, "page": 0, "size": 100, "totalItems": len(items), "totalPages": 1, "hasNext": False,
            "sort": ["id,asc"]}


@pytest.fixture
def backend(seed, monkeypatch, tmp_path):
    monkeypatch.setenv("REGBRIDGE_AI_BACKEND_URL", BASE)
    monkeypatch.setenv("REGBRIDGE_AI_API_KEY", KEY)
    monkeypatch.setenv("REGBRIDGE_AI_TODAY", "2026-10-17")
    monkeypatch.setenv("REGBRIDGE_AI_MODEL_DIR", str(tmp_path / "models"))
    monkeypatch.setattr(cli, "_embedder", lambda settings: HashingEmbedder())
    examples = labelled(seed)
    examples[0]["flags"] = ["exploration: below the usual threshold (confidence 0.300)"]
    with respx.mock(assert_all_called=False) as mock:
        current = [r for r in seed["requirements"] if r["current"]]
        mock.get(f"{BASE}/api/requirements").mock(return_value=httpx.Response(200, json=page(current)))
        mock.get(f"{BASE}/api/products").mock(return_value=httpx.Response(200, json=page(seed["products"])))
        mock.get(f"{BASE}/api/artifacts").mock(return_value=httpx.Response(200, json=page(seed["artifacts"])))
        mock.get(f"{BASE}/api/mappings").mock(side_effect=lambda request: httpx.Response(200, json=page(
            [m for m in seed["mappings"] if m["status"] == request.url.params["status"]])))
        na = [{"requirement": d["requirement"], "product": d["product"]} for d in seed["notApplicable"]]
        mock.get(f"{BASE}/api/applicability").mock(return_value=httpx.Response(200, json=page(na)))
        mock.get(f"{BASE}/api/training-examples").mock(return_value=httpx.Response(200, json=page(examples)))
        mock.get(f"{BASE}/api/environment").mock(return_value=httpx.Response(200, json={
            "dataKind": "synthetic", "otherEnvironmentUrl": None, "singleOperator": None, "synthetic": True}))
        mock.get(f"{BASE}/api/training-examples/not-applicable").mock(
            return_value=httpx.Response(200, json=page(na_examples(seed))))
        yield tmp_path / "models"


def test_train_dry_run_reports_and_saves_nothing(backend, capsys):
    assert cli.main(["train", "--dry-run"]) == 0
    out = capsys.readouterr().out
    assert " scope rejections left out (synthetic data)" in out
    assert "champion: 0+cold.hashing.f1 (cold)" in out and "challenger: 1+anchored.hashing.f1" in out
    assert "promotion judged on audit decisions: 0" in out          # the labelled examples carry no audit flag
    assert "decision: " in out and "(dry run: nothing saved)" in out
    assert not (backend / "registry.json").exists()


def test_train_records_the_challenger_and_models_lists_it(backend, capsys):
    assert cli.main(["train"]) == 0
    out = capsys.readouterr().out
    entries = json.loads((backend / "registry.json").read_text(encoding="utf-8"))["versions"]
    assert len(entries) == 1 and entries[0]["version"] == "1+anchored.hashing.f1"
    assert entries[0]["evaluation_rows"]["kind"] == "audit"
    assert entries[0]["status"] == ("champion" if "decision: PROMOTE" in out else "rejected")
    assert entries[0]["champion"]["version"] == "0+cold.hashing.f1" and entries[0]["decision"]
    assert cli.main(["models"]) == 0
    assert "1+anchored.hashing.f1" in capsys.readouterr().out


def test_evaluate_reports_live_precision_and_scope_flags(backend, capsys):
    assert cli.main(["evaluate"]) == 0
    out = capsys.readouterr().out
    assert "no trained versions yet" in out
    line = next(l for l in out.splitlines() if l.strip().startswith("0.1:"))
    assert "regular" in line and "exploration 1/1 approved" in line
    assert "scope flags: 3 of 3 confirmed not-applicable decisions would have been flagged" in out


def test_suggest_refuses_a_model_trained_on_the_other_data_kind(backend, seed_catalog, capsys):
    assert cli.data_kind(seed_catalog) == "synthetic"
    model = cold_start_model("hashing", 0.5)
    model.trained_on = "real"
    Registry(backend).add(model, {"trained_at": "t", "labels": {"total": 0}, "metrics": {}, "data_kind": "real"}, True)
    assert cli.main(["suggest", "--dry-run"]) == 3
    assert "trained on real data; this backend holds synthetic data" in capsys.readouterr().err
