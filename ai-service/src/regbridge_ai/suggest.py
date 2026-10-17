"""From catalog to suggestion runs: score every requirement x product cell, pick what to suggest, explain it, and
build the POST /api/suggestion-runs bodies.

Per cell (pairs the backend would skip are left out first: not-applicable cells, other data kind):
- "threshold": among the cell's top-k by probability (existing pairs included, so a well-covered cell doesn't
  collect weaker extras), every new pair at or above the model's threshold;
- "conflict": a new pair whose figures conflict but that would pass the threshold if they agreed. Approval is
  unlikely (approved = addresses AND complies), but the reviewer must see it to record the gap. "Would pass" is judged
  by conflict_relevance (the cold-start model in production, since 2026-10-17): a learned champion with a stricter
  threshold would otherwise stop showing conflicts;
- "exploration": a few new pairs from below the threshold (learn/active.py), flagged as such.
A random 20% of the run's new suggestions (any reason) is also flagged as the audit sample: their decisions judge
promotion, because they don't depend on any model's scores or on the order reviewers work in.
"""
import hashlib
import json
from dataclasses import dataclass, replace
from decimal import ROUND_HALF_UP, Decimal

from regbridge_ai.catalog import Catalog
from regbridge_ai.flags import MAX_FLAG_LENGTH
from regbridge_ai.learn.active import AUDIT_FLAG, EXPLORATION_FLAG, pick_audit, pick_exploration
from regbridge_ai.rank.features import Candidate, FeatureBuilder
from regbridge_ai.rank.model import MODEL_NAME, LinearModel
from regbridge_ai.rationale import build_rationale

MAX_SUGGESTIONS_PER_RUN = 200
MAX_FLAGS = 5


@dataclass(frozen=True)
class Suggestion:
    candidate: Candidate
    reason: str                 # threshold / conflict / exploration / existing (--include-existing only)
    probability: float
    rationale: str
    flags: tuple[str, ...]

    @property
    def confidence(self) -> float:
        """Rounded half-up to 3 decimals, as the backend does (so the stored value is the one shown here)."""
        return float(Decimal(repr(self.probability)).quantize(Decimal("0.001"), rounding=ROUND_HALF_UP))


def suggest(catalog: Catalog, builder: FeatureBuilder, model: LinearModel, top_k: int, retrieve_k: int,
            include_existing: bool = False, product_code: str | None = None, exploration_share: float = 0.0,
            exploration_max: int = 0, seed: int = 0, audit_share: float = 0.0,
            conflict_relevance: LinearModel | None = None) -> list[Suggestion]:
    relevance = conflict_relevance or model
    result = []
    pool = []   # new pairs not suggested: exploration candidates (candidate, probability, contributions)
    for requirement in catalog.requirements:
        for product in catalog.products:
            if product_code and product.code != product_code:
                continue
            if product.synthetic != requirement.synthetic:
                continue
            not_applicable = (requirement.id, product.id) in catalog.not_applicable
            if not_applicable and not include_existing:
                continue
            scored = []
            for c in builder.candidates(requirement, product, retrieve_k):
                x = builder.vector(c)
                scored.append((c, model.probability(x), model.contributions(x)))
            scored.sort(key=lambda t: (-t[1], t[0].artifact.code, t[0].artifact.version))
            chosen: dict[str, str] = {}
            if not not_applicable:
                for c, p, _ in scored[:top_k]:
                    if c.existing is None and p >= model.threshold:
                        chosen[c.artifact.id] = "threshold"
                for c, p, _ in scored:
                    if c.existing is None and c.quantities.conflicts and c.artifact.id not in chosen \
                            and _without_conflict(relevance, builder, c) >= relevance.threshold:
                        chosen[c.artifact.id] = "conflict"
            for c, p, contributions in scored:
                reason = chosen.get(c.artifact.id) or ("existing" if include_existing and c.existing else None)
                if reason:
                    result.append(Suggestion(c, reason, p, build_rationale(c, contributions, p, model.version, reason),
                                             _flags(c)))
                elif c.existing is None and not not_applicable:
                    pool.append((c, p, contributions))
    regular = sum(1 for s in result if s.reason != "existing")
    seed_text = f"{seed}|{model.version}|{catalog.today}|" + ",".join(
        f"{c.requirement.id}:{c.artifact.id}" for c, _, _ in pool)
    for i in pick_exploration([(c, p) for c, p, _ in pool], regular, exploration_share, exploration_max,
                              model.threshold, seed_text):
        c, p, contributions = pool[i]
        flags = (EXPLORATION_FLAG.format(confidence=p),) + _flags(c)
        result.append(Suggestion(c, "exploration", p, build_rationale(c, contributions, p, model.version, "exploration"),
                                 flags[:MAX_FLAGS]))
    new = [i for i, s in enumerate(result) if s.reason != "existing"]
    for i in pick_audit(len(new), audit_share, seed_text):
        s = result[new[i]]
        result[new[i]] = replace(s, flags=((AUDIT_FLAG,) + s.flags)[:MAX_FLAGS])
    return result


def _without_conflict(model: LinearModel, builder: FeatureBuilder, c: Candidate) -> float:
    """The probability the pair would have if its figures agreed (how relevant it is, apart from compliance)."""
    x = builder.vector(replace(c, features={**c.features, "qty_conflict": 0.0}))
    return model.probability(x)


def _flags(c: Candidate) -> tuple[str, ...]:
    flags = list(c.scope.flags) + c.quantities.conflicts
    return tuple(f[:MAX_FLAG_LENGTH] for f in dict.fromkeys(flags))[:MAX_FLAGS]


def run_bodies(suggestions: list[Suggestion], model: LinearModel) -> list[dict]:
    """POST bodies, at most 200 suggestions each, in a stable order. The idempotency key is a hash of the body, so a
    retry of the same run is replayed by the backend instead of creating it twice."""
    new = sorted((s for s in suggestions if s.reason != "existing"),
                 key=lambda s: (s.candidate.requirement.section, s.candidate.product.code, s.candidate.artifact.code,
                                s.candidate.requirement.id, s.candidate.artifact.id))
    bodies = []
    for start in range(0, len(new), MAX_SUGGESTIONS_PER_RUN):
        items = []
        for s in new[start:start + MAX_SUGGESTIONS_PER_RUN]:
            item = {"requirementId": s.candidate.requirement.id, "artifactId": s.candidate.artifact.id,
                    "confidence": s.confidence, "rationale": s.rationale}
            if s.flags:
                item["flags"] = list(s.flags)
            items.append(item)
        body = {"model": {"name": MODEL_NAME, "version": model.version}, "suggestions": items}
        digest = hashlib.sha256(json.dumps(body, sort_keys=True, ensure_ascii=True).encode("utf-8")).hexdigest()
        bodies.append({**body, "idempotencyKey": "run-" + digest})
    return bodies
