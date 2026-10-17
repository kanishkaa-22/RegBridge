"""Exploration: a few suggestions from below the threshold, so the model also learns where it is unsure and the
threshold can be checked. share x (regular suggestions) per run, rounded up, but at least 1 when any candidate is
eligible (otherwise learning would stop exactly when the AI has nothing new to suggest), at most max_count; drawn from
candidates with probability between 0.15 and the threshold, weighted by uncertainty p(1 - p), with a seeded random
generator (same inputs, same picks). Each carries a flag saying it is exploration, so reviewers know, and so its
decisions can be measured separately."""
import hashlib
import math

import numpy as np

EXPLORATION_FLOOR = 0.15
EXPLORATION_FLAG = "exploration: below the usual threshold (confidence {confidence:.3f})"
AUDIT_FLAG = "audit: random sample for evaluation"


def pick_audit(count_new: int, share: float, seed_text: str) -> list[int]:
    """The audit sample: share x (new suggestions of the run), rounded up, drawn uniformly at random (seeded).
    Uniform on purpose: these decisions judge promotion, so they must not depend on any model's scores."""
    count = min(count_new, math.ceil(share * count_new)) if share > 0 else 0
    if count <= 0:
        return []
    seed = int.from_bytes(hashlib.sha256(("audit|" + seed_text).encode("utf-8")).digest()[:8], "big")
    return sorted(np.random.default_rng(seed).choice(count_new, size=count, replace=False).tolist())


def pick_exploration(pool: list[tuple[object, float]], regular: int, share: float, max_count: int, threshold: float,
                     seed_text: str) -> list[int]:
    """Indexes into pool (candidate, probability) to explore, in pool order."""
    eligible = [i for i, (_, p) in enumerate(pool) if EXPLORATION_FLOOR <= p < threshold]
    count = min(max_count, max(1, math.ceil(share * regular)), len(eligible)) if share > 0 else 0
    if count <= 0:
        return []
    weights = np.array([pool[i][1] * (1 - pool[i][1]) for i in eligible])
    seed = int.from_bytes(hashlib.sha256(seed_text.encode("utf-8")).digest()[:8], "big")
    rng = np.random.default_rng(seed)
    chosen = rng.choice(len(eligible), size=count, replace=False, p=weights / weights.sum())
    return sorted(eligible[i] for i in chosen)
