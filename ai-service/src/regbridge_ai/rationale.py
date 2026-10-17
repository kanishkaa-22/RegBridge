"""The reviewer-facing explanation of a suggestion, built from the model's largest feature contributions (so it says
what really drove the score), plus the figures checked. At most 1000 characters (the backend's limit)."""
from regbridge_ai.rank.features import Candidate

MAX_RATIONALE_LENGTH = 1000
_EXCERPT = 90


def _excerpt(text: str) -> str:
    text = " ".join(text.split())
    return text if len(text) <= _EXCERPT else text[:_EXCERPT - 1].rstrip() + "…"


def _phrase(feature: str, c: Candidate) -> str | None:
    f = c.features
    if feature in ("emb_cover", "emb_max"):
        r, a, sim = c.best_pair
        return f"similar wording ({sim:.2f}): '{_excerpt(r)}' ~ '{_excerpt(a)}'"
    if feature == "bm25":
        return "shared rare words: " + ", ".join(c.shared_terms) if c.shared_terms else None
    if feature == "glossary":
        return "shared insurance terms: " + ", ".join(t.replace("_", " ") for t in c.shared_glossary) \
            if c.shared_glossary else None
    if feature.startswith("type_"):
        return f"artifact type {c.artifact.kind.replace('form_', 'form: ')}"
    if feature == "line_fit":
        return "the requirement is written for this product's line" if f["line_fit"] > 0 \
            else "the requirement is written for another line" if f["line_fit"] < 0 else None
    if feature == "exclusion":
        return "the requirement excludes this product's line" if f["exclusion"] else None
    if feature == "qty_agree":
        return "same figures: " + ", ".join(f"{r.display} ({r.anchor})" for r, _ in c.quantities.agree) \
            if c.quantities.agree else None
    if feature == "qty_conflict":
        return "conflicting figures: " + "; ".join(x.split(": ", 1)[1] for x in c.quantities.conflicts) \
            if c.quantities.conflicts else None
    return None


def build_rationale(c: Candidate, contributions: dict[str, float], probability: float, model_version: str,
                    reason: str) -> str:
    ranked = sorted(contributions.items(), key=lambda kv: (-kv[1], kv[0]))
    positives = [p for name, v in ranked if v > 0 and (p := _phrase(name, c))]
    negatives = [p for name, v in sorted(contributions.items(), key=lambda kv: (kv[1], kv[0]))
                 if v < -0.5 and (p := _phrase(name, c))]
    parts = []
    if reason == "exploration":
        parts.append("Exploration: shown below the usual threshold, so reviewers' decisions teach the model where it "
                     "is unsure.")
    if reason == "conflict":
        parts.append("Shown although approval is unlikely: the artifact appears to address the requirement but its "
                     "figures conflict (approve only if it complies).")
    parts.append(f"{c.artifact.code} v{c.artifact.version} for {c.requirement.section}. Strongest reasons: "
                 + ("; ".join(dict.fromkeys(positives[:3])) or "none") + ".")
    if negatives:
        parts.append("Against: " + negatives[0] + ".")
    if c.quantities.stricter:
        parts.append("Note: " + "; ".join(c.quantities.stricter) + ".")
    parts.append(f"Model regbridge-ranker {model_version}, p = {probability:.3f}.")
    text = " ".join(parts)
    return text if len(text) <= MAX_RATIONALE_LENGTH else text[:MAX_RATIONALE_LENGTH - 1] + "…"
