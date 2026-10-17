"""Champion/challenger: a new model version becomes active only if it is measurably better (approved rule)."""
from dataclasses import dataclass, field

import numpy as np

from regbridge_ai.learn.evaluate import bootstrap_wins

BOOTSTRAP_RESAMPLES = 200
BOOTSTRAP_MIN_WIN_SHARE = 0.8
MAX_BRIER_LOSS = 0.01
MAX_PRECISION_LOSS = 0.02


@dataclass
class Decision:
    promote: bool
    reasons: list[str] = field(default_factory=list)
    win_share: float | None = None


def decide(counts: dict, challenger: dict, champion: dict, groups: np.ndarray, y: np.ndarray,
           p_challenger: np.ndarray, p_champion: np.ndarray, min_labels: int, min_per_class: int, min_gain: float,
           seed: int, what: str = "decisions") -> Decision:
    """All must hold: enough labels, average precision up by min_gain, the challenger wins in >= 80% of bootstrap
    resamples over requirement families, Brier not worse by more than 0.01, precision at the threshold not lower by
    more than 0.02."""
    reasons, ok = [], True
    if counts["total"] < min_labels or counts["positive"] < min_per_class or counts["negative"] < min_per_class:
        return Decision(False, [f"not enough {what}: {counts['total']} ({counts['positive']} approved, "
                                f"{counts['negative']} rejected); need {min_labels} with {min_per_class} of each"])
    ap_new, ap_old = challenger["average_precision"], champion["average_precision"]
    gain = (ap_new or 0) - (ap_old or 0)
    ok &= _check(reasons, gain >= min_gain, f"average precision {ap_old} -> {ap_new} (gain {gain:+.4f}, need +{min_gain})")
    share = bootstrap_wins(groups, y, p_challenger, p_champion, BOOTSTRAP_RESAMPLES, seed)
    ok &= _check(reasons, share is not None and share >= BOOTSTRAP_MIN_WIN_SHARE,
                 f"wins {share if share is None else round(share, 3)} of bootstrap resamples (need {BOOTSTRAP_MIN_WIN_SHARE})")
    brier_loss = (challenger["brier"] or 0) - (champion["brier"] or 0)
    ok &= _check(reasons, brier_loss <= MAX_BRIER_LOSS,
                 f"Brier {champion['brier']} -> {challenger['brier']} (may worsen by at most {MAX_BRIER_LOSS})")
    p_new, p_old = challenger["precision"] or 0, champion["precision"] or 0
    ok &= _check(reasons, p_new >= p_old - MAX_PRECISION_LOSS,
                 f"precision at threshold {champion['precision']} -> {challenger['precision']} "
                 f"(may drop by at most {MAX_PRECISION_LOSS})")
    return Decision(ok, reasons, share)


def _check(reasons: list[str], passed: bool, text: str) -> bool:
    reasons.append(("ok: " if passed else "FAILED: ") + text)
    return passed
