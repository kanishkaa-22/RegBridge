"""The pipeline on the seed fixture with the deterministic HashingEmbedder (no model, no network)."""
import datetime as dt
import json

import pytest

from regbridge_ai.catalog import Catalog
from regbridge_ai.rank.cold_start import cold_start_model
from regbridge_ai.rank.features import FEATURES, FeatureBuilder
from regbridge_ai.rationale import MAX_RATIONALE_LENGTH
from regbridge_ai.retrieve.embedder import HashingEmbedder
from regbridge_ai.suggest import MAX_SUGGESTIONS_PER_RUN, Suggestion, run_bodies, suggest


def run(catalog, threshold=0.5, **kwargs):
    builder = FeatureBuilder(catalog, HashingEmbedder())
    model = cold_start_model("hashing", threshold)
    return builder, model, suggest(catalog, builder, model, top_k=3, retrieve_k=20, **kwargs)


def pair(catalog, builder, section, artifact_code):
    requirement = next(r for r in catalog.requirements if r.section == section)
    artifact = next(a for a in catalog.artifacts if a.code == artifact_code)
    product = next(p for p in catalog.products if p.id == artifact.product_id)
    return next(c for c in builder.candidates(requirement, product, 100) if c.artifact.id == artifact.id)


def test_seed_flags_include_the_cgl_g02_15_vs_14_days_conflict(seed_catalog):
    builder = FeatureBuilder(seed_catalog, HashingEmbedder())
    cgl_g02 = pair(seed_catalog, builder, "Regulation 11(3)", "CGL-G02")
    assert cgl_g02.quantities.conflicts == ["number_mismatch: 15 days vs 14 days"]
    assert cgl_g02.existing == "pending"                       # in the seed it is a pending suggestion
    assert pair(seed_catalog, builder, "Regulation 11(3)", "CVP-G02").quantities.conflicts == []   # 14 = fourteen
    assert pair(seed_catalog, builder, "Regulation 14(2)", "CGL-G01").quantities.conflicts == \
        ["number_mismatch: 21 days vs 15 days"]
    assert pair(seed_catalog, builder, "Regulation 14(2)", "CVP-G01").quantities.stricter == \
        ["stricter than required: 48 hours vs 72 hours (appoint)"]
    assert pair(seed_catalog, builder, "Regulation 11(1)", "CGL-G02").quantities.conflicts == \
        ["unit_mismatch: 3 working days vs 3 days (acknowledge)"]
    assert pair(seed_catalog, builder, "Regulation 6(1)", "CVP-W01").scope.flags == \
        ("possible_exclusion: Regulation 6(1) excludes motor insurance policies; SYN-CVP is motor_commercial",)
    assert pair(seed_catalog, builder, "Para 3.2", "CGL-W01").scope.flags == \
        ("possible_scope: Para 3.2 applies to motor insurance policies; SYN-CGL is liability",)


def test_suggestions_skip_what_the_backend_would_skip(seed_catalog):
    _, _, suggestions = run(seed_catalog, threshold=0.0)    # threshold 0: everything in a cell's top 3 qualifies
    assert suggestions
    for s in suggestions:
        c = s.candidate
        assert c.existing is None
        assert (c.requirement.id, c.product.id) not in seed_catalog.not_applicable
        assert c.artifact.expiration is None or c.artifact.expiration > seed_catalog.today
    cells = {}
    for s in suggestions:
        if s.reason == "threshold":
            cells.setdefault((s.candidate.requirement.id, s.candidate.product.id), []).append(s)
    assert max(len(v) for v in cells.values()) <= 3


def test_existing_pairs_are_shown_only_on_request(seed_catalog):
    _, _, with_existing = run(seed_catalog, include_existing=True)
    existing = [s for s in with_existing if s.reason == "existing"]
    assert existing and all(s.candidate.existing for s in existing)
    rejected_na = [s for s in existing if s.candidate.artifact.code == "CVP-W01"
                   and s.candidate.requirement.section == "Regulation 6(1)"]
    assert rejected_na[0].flags[0].startswith("possible_exclusion")


def test_results_are_deterministic(seed_catalog, seed):
    first = [(s.candidate.requirement.id, s.candidate.artifact.id, s.probability, s.rationale)
             for s in run(seed_catalog, threshold=0.2)[2]]
    again = Catalog.build(seed["requirements"], seed["products"], seed["artifacts"], seed["mappings"],
                          seed["notApplicable"], seed_catalog.today)
    second = [(s.candidate.requirement.id, s.candidate.artifact.id, s.probability, s.rationale)
              for s in run(again, threshold=0.2)[2]]
    assert first == second and first


def test_a_relevant_but_conflicting_pair_is_shown_with_its_reason(seed_catalog):
    # make CGL-G02 x 11(1) a new pair: with the hashing embedder it is the cell's clear best match
    builder, model, _ = run(seed_catalog)
    c = pair(seed_catalog, builder, "Regulation 11(1)", "CGL-G02")
    assert c.existing is None and c.quantities.conflicts
    p = model.probability(builder.vector(c))
    _, _, suggestions = run(seed_catalog, threshold=min(0.99, p + 0.01))   # it can't pass the threshold itself
    shown = [s for s in suggestions if s.candidate.artifact.id == c.artifact.id
             and s.candidate.requirement.id == c.requirement.id]
    without_conflict = model.probability(builder.vector(c) * [0 if f == "qty_conflict" else 1 for f in FEATURES])
    if without_conflict >= p + 0.01:
        assert shown and shown[0].reason == "conflict"
        assert shown[0].rationale.startswith("Shown although approval is unlikely")
        assert "unit_mismatch: 3 working days vs 3 days (acknowledge)" in shown[0].flags
    else:
        pytest.fail("the hashing embedder should make this pair relevant apart from its conflict")


def test_rationale_is_short_and_names_the_model(seed_catalog):
    _, model, suggestions = run(seed_catalog, threshold=0.0)
    assert all(len(s.rationale) <= MAX_RATIONALE_LENGTH for s in suggestions)
    assert all(f"Model regbridge-ranker {model.version}" in s.rationale for s in suggestions)
    assert all("Strongest reasons:" in s.rationale for s in suggestions)


def test_run_bodies_chunk_at_200_and_have_a_stable_idempotency_key(seed_catalog):
    _, model, suggestions = run(seed_catalog, threshold=0.0)
    many = (suggestions * (450 // len(suggestions) + 1))[:450]
    bodies = run_bodies(many, model)
    assert [len(b["suggestions"]) for b in bodies] == [200, 200, 50]
    assert MAX_SUGGESTIONS_PER_RUN == 200
    assert run_bodies(many, model) == bodies                              # same input, same keys
    assert len({b["idempotencyKey"] for b in bodies}) == 3
    assert run_bodies(many[:449], model)[-1]["idempotencyKey"] != bodies[-1]["idempotencyKey"]
    item = bodies[0]["suggestions"][0]
    assert set(item) <= {"requirementId", "artifactId", "confidence", "rationale", "flags"}
    assert all("flags" not in i or i["flags"] for b in bodies for i in b["suggestions"])   # no empty flag lists
    assert bodies[0]["model"] == {"name": "regbridge-ranker", "version": model.version}
    json.dumps(bodies)   # serialisable


def test_confidence_is_rounded_half_up_like_the_backend(seed_catalog):
    s = run(seed_catalog, threshold=0.0)[2][0]
    assert Suggestion(s.candidate, "threshold", 0.7225, "r", ()).confidence == 0.723   # round() would give 0.722
    assert Suggestion(s.candidate, "threshold", 0.0005, "r", ()).confidence == 0.001
    assert Suggestion(s.candidate, "threshold", 0.99949, "r", ()).confidence == 0.999


def test_other_data_kind_is_never_paired(seed):
    products = [{**p, "synthetic": False} if p["code"] == "SYN-CGL" else p for p in seed["products"]]
    catalog = Catalog.build(seed["requirements"], products, seed["artifacts"], seed["mappings"], seed["notApplicable"],
                            dt.date(2026, 10, 17))
    _, _, suggestions = run(catalog, threshold=0.0)
    assert all(s.candidate.product.code != "SYN-CGL" for s in suggestions)


def test_a_requirements_context_informs_scope_and_meaning_but_never_its_figures_or_quoted_sentence():
    """Shaped like the circular's Para 4.2 (fictitious wording): the life-only scope is only in its heading."""
    context = [{"kind": "heading", "label": "Para 4", "text": "Benefit Illustration for Life insurance products"},
               {"kind": "lead_in", "label": "Para 4", "text": "Insurers shall give it within 30 days:"}]
    requirement = {"id": "r1", "regulationId": "g1", "regulationCitation": "SYN/CIR/1", "section": "Para 4.2",
                   "verbatimText": "Such benefit illustration shall form part of the policy document.",
                   "current": True, "synthetic": True, "context": context}
    product = {"id": "p1", "code": "SYN-HLT", "name": "[FICTITIOUS] Health", "lineOfBusiness": "health_indemnity",
               "synthetic": True}
    artifact = {"id": "a1", "productId": "p1", "productCode": "SYN-HLT", "type": "form", "code": "HLT-W01",
                "version": 1, "title": "Policy wording",
                "body": "The policy document includes the benefit illustration within 15 days.",
                "attributes": {}, "effectiveDate": "2025-01-01", "expirationDate": None, "synthetic": True}
    with_context = Catalog.build([requirement], [product], [artifact], [], [], dt.date(2026, 10, 28))
    without = Catalog.build([{**requirement, "context": []}], [product], [artifact], [], [], dt.date(2026, 10, 28))

    def candidate(catalog):
        builder = FeatureBuilder(catalog, HashingEmbedder())
        return builder.candidates(catalog.requirements[0], catalog.products[0], 10)[0]

    scoped, plain = candidate(with_context), candidate(without)
    assert with_context.requirements[0].context.startswith("Benefit Illustration for Life insurance products")
    assert scoped.scope.flags and scoped.scope.flags[0].startswith("possible_scope: Para 4.2 applies to Life insurance")
    assert plain.scope.flags == ()
    assert scoped.quantities.conflicts == [] == plain.quantities.conflicts      # the lead-in's 30 days is not a figure
    assert scoped.best_pair[0] == "Such benefit illustration shall form part of the policy document."
    assert scoped.features["emb_max"] != plain.features["emb_max"]                 # its meaning includes the context
