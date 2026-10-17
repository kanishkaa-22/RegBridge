import datetime as dt
import math

import numpy as np

from regbridge_ai.catalog import Artifact, newest_non_expired, parse_artifact
from regbridge_ai.rank.cold_start import cold_start_model
from regbridge_ai.rank.features import FEATURES
from regbridge_ai.rank.model import LinearModel

TODAY = dt.date(2026, 10, 17)


def art(code, version, effective, expiration, product="P1"):
    return Artifact(f"{code}-v{version}", product, product, "form", code, version, code, "", {},
                    dt.date.fromisoformat(effective), dt.date.fromisoformat(expiration) if expiration else None, True)


def test_newest_non_expired_version_per_family_includes_future_versions():
    chosen = newest_non_expired([
        art("W01", 1, "2024-04-01", "2026-04-01"), art("W01", 2, "2026-04-01", None),          # v1 expired
        art("R06", 1, "2024-04-01", "2027-01-01"), art("R06", 2, "2027-01-01", None),          # v2 in the future
        art("OLD", 1, "2020-01-01", "2026-10-17"),                                              # expires today
        art("W01", 1, "2024-04-01", None, product="P2"),                                        # other product
    ], TODAY)
    assert [a.id for a in chosen] == ["R06-v2", "W01-v2", "W01-v1"]


def test_parse_artifact_accepts_attributes_as_object_or_string():
    base = {"id": "a", "productId": "p", "productCode": "SYN-CVP", "type": "rate", "code": "CVP-R06", "version": 2,
            "title": "Scale", "effectiveDate": "2027-01-01", "expirationDate": None, "synthetic": True, "body": "B"}
    assert parse_artifact({**base, "attributes": {"unit": "share"}}).attributes == {"unit": "share"}
    assert parse_artifact({**base, "attributes": '{"unit": "share"}'}).attributes == {"unit": "share"}
    form = parse_artifact({**base, "type": "form", "attributes": {"form_kind": "cis"}})
    assert form.kind == "form_cis" and form.expiration is None


def test_catalog_keeps_current_requirements_and_existing_pairs(seed_catalog, seed):
    assert len(seed_catalog.requirements) == sum(1 for r in seed["requirements"] if r["current"])
    assert len(seed_catalog.existing) == len(seed["mappings"])
    assert len(seed_catalog.not_applicable) == 3
    assert all(a.expiration is None or a.expiration > seed_catalog.today for a in seed_catalog.artifacts)


def test_model_json_round_trip_and_exact_contributions():
    m = LinearModel("1+lr.test.f1", ["a", "b"], [1.0, 0.0], [2.0, 1.0], [0.5, -1.0], 0.25, 0.6, "synthetic")
    again = LinearModel.from_json(m.to_json())
    assert again == m
    x = np.array([3.0, 2.0])
    contributions = m.contributions(x)
    assert contributions == {"a": 0.5, "b": -2.0}                    # coef x (x - mean) / scale
    assert math.isclose(m.logit(x), 0.25 + sum(contributions.values()))
    assert math.isclose(m.probability(x), 1 / (1 + math.exp(-m.logit(x))))


def test_cold_start_model_uses_every_feature_and_names_its_version():
    m = cold_start_model("bge-small", 0.5)
    assert m.version == "0+cold.bge-small.f1" and m.features == FEATURES and m.trained_on == "none"
    weights = dict(zip(m.features, m.coef))
    assert weights["qty_conflict"] < 0 and weights["exclusion"] < 0 and weights["emb_cover"] > 0
    assert all(weights["type_" + k] == 0 for k in ("rule", "rate", "guideline"))   # types neutral before learning
