"""Training a challenger and evaluating it against the champion on the same held-out folds.

Recipe "lr": standardised features -> logistic regression (lbfgs, C=1, deterministic) -> Platt calibration fitted on
the out-of-fold logits (a sigmoid over a*logit + b), folded back into the linear model (coef*a, intercept*a + b), so
each feature's contribution stays exact. From 500 labels an isotonic mapping replaces Platt.

Fair comparison: per fold, the challenger trains on the fold's training part; an "lr" champion trains on the same
training part but only on decisions it had (decidedAt <= its cutoff); a cold-start champion needs no training.
Both are scored on the same held-out families.
"""
import math
from dataclasses import dataclass

import numpy as np
from sklearn.isotonic import IsotonicRegression
from sklearn.linear_model import LogisticRegression

from regbridge_ai.learn.dataset import Dataset, now_utc
from regbridge_ai.learn.evaluate import choose_threshold, group_folds, metrics
from regbridge_ai.rank.features import FEATURE_SCHEMA, FEATURES
from regbridge_ai.rank.model import LinearModel

ISOTONIC_FROM = 500
C = 1.0


@dataclass
class Evaluation:
    model: LinearModel | None        # the trained challenger (None for an evaluation of the champion only)
    oof_probabilities: np.ndarray    # held-out probability per row
    metrics: dict
    target_reached: bool


def fit_lr(x: np.ndarray, y: np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray, float]:
    """(mean, scale, coef, intercept) on standardised features; a single-class training set gives its base rate."""
    mean = x.mean(axis=0)
    scale = x.std(axis=0)
    scale[scale == 0] = 1.0
    if len(set(y.tolist())) < 2:
        rate = min(max(y.mean(), 1e-3), 1 - 1e-3)
        return mean, scale, np.zeros(x.shape[1]), math.log(rate / (1 - rate))
    lr = LogisticRegression(C=C, solver="lbfgs", max_iter=5000)
    lr.fit((x - mean) / scale, y)
    return mean, scale, lr.coef_[0], float(lr.intercept_[0])


def _logits(x: np.ndarray, fitted) -> np.ndarray:
    mean, scale, coef, intercept = fitted
    return intercept + ((x - mean) / scale) @ coef


def _platt(z: np.ndarray, y: np.ndarray) -> tuple[float, float]:
    if len(set(y.tolist())) < 2:
        return 1.0, 0.0
    lr = LogisticRegression(C=1e6, solver="lbfgs", max_iter=5000)
    lr.fit(z.reshape(-1, 1), y)
    return float(lr.coef_[0][0]), float(lr.intercept_[0])


def _sigmoid(z: np.ndarray) -> np.ndarray:
    return 1.0 / (1.0 + np.exp(-z))


def oof_logits(data: Dataset, folds, cutoff: str | None = None) -> np.ndarray:
    """Out-of-fold logits of the lr recipe; with a cutoff, each fold trains only on decisions up to it."""
    z = np.zeros(len(data.y))
    decided = np.array([r.decided_at for r in data.rows])
    for train, test in folds:
        if cutoff is not None:
            train = train[decided[train] <= cutoff]
        if len(train) == 0:
            z[test] = 0.0
            continue
        z[test] = _logits(data.x[test], fit_lr(data.x[train], data.y[train]))
    return z


def calibrated(z: np.ndarray, y: np.ndarray) -> tuple[np.ndarray, tuple[float, float] | None, list | None]:
    """Held-out probabilities plus the calibration that produced them (Platt, or isotonic from 500 labels)."""
    if len(y) >= ISOTONIC_FROM and len(set(y.tolist())) == 2:
        iso = IsotonicRegression(out_of_bounds="clip", y_min=0.0, y_max=1.0).fit(z, y)
        return iso.predict(z), None, [iso.X_thresholds_.tolist(), iso.y_thresholds_.tolist()]
    a, b = _platt(z, y)
    return _sigmoid(a * z + b), (a, b), None


def train_challenger(data: Dataset, number: int, embedder_name: str, target_precision: float) -> Evaluation:
    folds = group_folds(data.groups)
    z = oof_logits(data, folds)
    p, platt, iso = calibrated(z, data.y)
    threshold, reached = choose_threshold(p, data.y, target_precision)
    mean, scale, coef, intercept = fit_lr(data.x, data.y)
    if platt:
        a, b = platt
        coef, intercept = coef * a, intercept * a + b
    model = LinearModel(
        version=f"{number}+lr.{embedder_name}.{FEATURE_SCHEMA}", features=list(FEATURES),
        mean=[round(float(v), 8) for v in mean], scale=[round(float(v), 8) for v in scale],
        coef=[round(float(v), 8) for v in coef], intercept=round(float(intercept), 8), threshold=threshold,
        trained_on=data.data_kind, recipe="lr", cutoff=max((r.decided_at for r in data.rows), default=None),
        isotonic=iso)
    return Evaluation(model, p, metrics(p, data.y, threshold), reached)


def evaluate_champion(champion: LinearModel, data: Dataset) -> Evaluation:
    """The champion's held-out performance on the same folds (see the module comment)."""
    if champion.recipe == "cold":
        p = np.array([champion.probability(x) for x in data.x])
    else:
        z = oof_logits(data, group_folds(data.groups), cutoff=champion.cutoff)
        p, _, _ = calibrated(z, data.y)
    return Evaluation(None, p, metrics(p, data.y, champion.threshold), True)


__all__ = ["Evaluation", "train_challenger", "evaluate_champion", "fit_lr", "oof_logits", "calibrated", "now_utc"]
