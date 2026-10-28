"""Training data from reviewer decisions (GET /api/training-examples + /not-applicable).

Labels: approved = 1, rejected = 0 (approved means the artifact addresses the requirement AND complies). Pending
mappings are never examples. Not-applicable decisions are about scope, not wording, so they are not text negatives:
a rejected mapping whose requirement x product has a confirmed (not withdrawn) not-applicable decision is left out
too (the rejection was about scope). Each row keeps the requirement family, so evaluation can keep all wordings of
one requirement in the same fold (no leakage).
"""
import datetime as dt
from dataclasses import dataclass

import numpy as np

from regbridge_ai.catalog import Artifact, Catalog, Product, Requirement, context_of, parse_artifact
from regbridge_ai.rank.features import Candidate, FeatureBuilder
from regbridge_ai.retrieve.embedder import Embedder

EXPLORATION_PREFIX = "exploration:"
AUDIT_PREFIX = "audit:"


@dataclass(frozen=True)
class Row:
    mapping_id: str
    label: int
    family_id: str
    decided_at: str          # ISO-8601 UTC, sortable
    model_version: str | None
    exploration: bool
    candidate: Candidate
    audit: bool = False      # part of a run's random audit sample (used to judge promotion)


@dataclass
class Dataset:
    rows: list[Row]
    x: np.ndarray
    y: np.ndarray
    groups: np.ndarray
    data_kind: str           # synthetic / real
    left_out_scope: int      # rejected mappings left out because the pair is not applicable

    @property
    def audit(self) -> np.ndarray:
        return np.array([r.audit for r in self.rows], dtype=bool)

    @property
    def counts(self) -> dict[str, int]:
        return {"total": len(self.rows), "positive": int(self.y.sum()), "negative": int(len(self.y) - self.y.sum()),
                "groups": len(set(self.groups.tolist())), "left_out_scope": self.left_out_scope,
                "audit": int(self.audit.sum()) if self.rows else 0}

    def subset(self, mask: np.ndarray) -> "Dataset":
        rows = [r for r, keep in zip(self.rows, mask) if keep]
        return Dataset(rows, self.x[mask], self.y[mask], self.groups[mask], self.data_kind, self.left_out_scope)


class MixedDataKindError(ValueError):
    pass


def build_dataset(examples: list[dict], not_applicable: list[dict], catalog: Catalog,
                  embedder: Embedder) -> tuple[Dataset, FeatureBuilder]:
    scope_pairs = {(d["requirement"]["id"], d["product"]["id"]) for d in not_applicable if not d["withdrawn"]}
    kinds = {e["synthetic"] for e in examples}
    if len(kinds) > 1:
        raise MixedDataKindError("training examples mix synthetic and real data")
    usable, left_out = [], 0
    for e in examples:
        if e["status"] not in ("approved", "rejected"):
            continue
        if e["status"] == "rejected" and (e["requirement"]["id"], e["artifact"]["productId"]) in scope_pairs:
            left_out += 1
            continue
        usable.append(e)
    requirements = {e["requirement"]["id"]: _requirement(e) for e in usable}
    artifacts = {e["artifact"]["id"]: _artifact(e) for e in usable}
    builder = FeatureBuilder(catalog, embedder, list(requirements.values()), list(artifacts.values()))
    products = {p.id: p for p in catalog.products}
    rows = []
    for e in sorted(usable, key=lambda e: (e["decidedAt"], e["mappingId"])):
        a = artifacts[e["artifact"]["id"]]
        product = products.get(a.product_id) or Product(a.product_id, a.product_code, a.product_code,
                                                        e["artifact"].get("lineOfBusiness") or "", a.synthetic)
        candidate = builder.pair(requirements[e["requirement"]["id"]], product, a)
        rows.append(Row(e["mappingId"], 1 if e["status"] == "approved" else 0, e["requirement"]["familyId"],
                        e["decidedAt"], (e.get("suggestion") or {}).get("modelVersion"),
                        any(f.startswith(EXPLORATION_PREFIX) for f in e.get("flags") or []), candidate,
                        any(f.startswith(AUDIT_PREFIX) for f in e.get("flags") or [])))
    x = np.array([builder.vector(r.candidate) for r in rows]) if rows else np.zeros((0, 0))
    y = np.array([r.label for r in rows], dtype=int)
    groups = np.array([r.family_id for r in rows])
    kind = "none" if not kinds else ("synthetic" if kinds.pop() else "real")
    return Dataset(rows, x, y, groups, kind, left_out), builder


def _requirement(e: dict) -> Requirement:
    r = e["requirement"]
    return Requirement(r["id"], r["regulationId"], r["citation"], r["section"], r["verbatimText"], e["synthetic"],
                       context_of(r.get("context")))


def _artifact(e: dict) -> Artifact:
    a = e["artifact"]
    return parse_artifact({"id": a["id"], "productId": a["productId"], "productCode": a["productCode"],
                           "type": a["type"], "code": a["code"], "version": a["version"], "title": a["title"],
                           "body": a.get("body"), "attributes": a.get("attributes"),
                           "effectiveDate": a["effectiveDate"], "expirationDate": a.get("expirationDate"),
                           "synthetic": e["synthetic"]})


def now_utc() -> str:
    return dt.datetime.now(dt.UTC).strftime("%Y-%m-%dT%H:%M:%SZ")
