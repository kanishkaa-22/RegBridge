"""Metrics on held-out predictions: precision, recall and F1 at the threshold, average precision (area under the
precision-recall curve), Brier score, expected calibration error (ECE) with a reliability table, and a paired
bootstrap over requirement families to see how often one model beats another."""
import numpy as np
from sklearn.metrics import average_precision_score, brier_score_loss
from sklearn.model_selection import GroupKFold

N_BINS = 10


def group_folds(groups: np.ndarray, n_splits: int = 5) -> list[tuple[np.ndarray, np.ndarray]]:
    """GroupKFold by requirement family (every wording of a requirement stays on one side). Deterministic."""
    n_groups = len(set(groups.tolist()))
    if n_groups < 2:
        return []
    splitter = GroupKFold(n_splits=min(n_splits, n_groups))
    return list(splitter.split(np.zeros(len(groups)), groups=groups))


def metrics(probabilities: np.ndarray, y: np.ndarray, threshold: float) -> dict:
    p, y = np.asarray(probabilities, dtype=float), np.asarray(y, dtype=int)
    predicted = p >= threshold
    tp = int((predicted & (y == 1)).sum())
    fp = int((predicted & (y == 0)).sum())
    fn = int((~predicted & (y == 1)).sum())
    precision = tp / (tp + fp) if tp + fp else None
    recall = tp / (tp + fn) if tp + fn else None
    f1 = 2 * precision * recall / (precision + recall) if precision and recall else None
    both = 0 < y.sum() < len(y)
    return {
        "n": int(len(y)), "positives": int(y.sum()), "threshold": round(float(threshold), 4),
        "predicted_positive": int(predicted.sum()),
        "precision": _r(precision), "recall": _r(recall), "f1": _r(f1),
        "average_precision": _r(average_precision_score(y, p)) if both else None,
        "brier": _r(brier_score_loss(y, p, pos_label=1)) if len(y) else None,
        "ece": _r(ece(p, y)) if len(y) else None,
        "reliability": reliability(p, y),
    }


def reliability(p: np.ndarray, y: np.ndarray) -> list[dict]:
    """Per confidence bin: how many, average stated confidence, actual approval rate."""
    bins = np.minimum((p * N_BINS).astype(int), N_BINS - 1)
    table = []
    for b in range(N_BINS):
        mask = bins == b
        if mask.any():
            table.append({"bin": f"{b / N_BINS:.1f}-{(b + 1) / N_BINS:.1f}", "n": int(mask.sum()),
                          "confidence": _r(p[mask].mean()), "approved": _r(y[mask].mean())})
    return table


def ece(p: np.ndarray, y: np.ndarray) -> float:
    bins = np.minimum((p * N_BINS).astype(int), N_BINS - 1)
    return float(sum(abs(p[bins == b].mean() - y[bins == b].mean()) * (bins == b).sum()
                     for b in range(N_BINS) if (bins == b).any()) / len(y))


def choose_threshold(p: np.ndarray, y: np.ndarray, target_precision: float) -> tuple[float, bool]:
    """The lowest threshold whose precision reaches the target (most recall at that precision); 0.5 if none does."""
    for t in sorted(set(np.round(p, 6).tolist())):
        predicted = p >= t
        if predicted.any() and (y[predicted] == 1).mean() >= target_precision:
            return float(t), True
    return 0.5, False


def bootstrap_wins(groups: np.ndarray, y: np.ndarray, p_new: np.ndarray, p_old: np.ndarray, resamples: int,
                   seed: int) -> float | None:
    """Share of resamples (drawing requirement families with replacement) in which the new model's average precision
    beats the old one's. Families, not pairs, are resampled: pairs of one requirement are not independent."""
    rng = np.random.default_rng(seed)
    families = np.array(sorted(set(groups.tolist())))
    index = {f: np.flatnonzero(groups == f) for f in families}
    wins = valid = 0
    for _ in range(resamples):
        rows = np.concatenate([index[f] for f in rng.choice(families, size=len(families), replace=True)])
        if 0 < y[rows].sum() < len(rows):
            valid += 1
            wins += average_precision_score(y[rows], p_new[rows]) > average_precision_score(y[rows], p_old[rows])
    return wins / valid if valid else None


def _r(v) -> float | None:
    return None if v is None else round(float(v), 4)
