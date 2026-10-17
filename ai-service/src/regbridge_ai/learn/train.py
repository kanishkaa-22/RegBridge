"""Training a challenger and evaluating it against the champion on the same held-out folds.

Recipe "anchored" (default since 2026-10-17, pre-registered): logit = cold-start logit + b + w . standardised
features, fitted by L-BFGS with an L2 penalty (lambda = 10) on w only, so with few or biased decisions the model stays
close to the cold start instead of learning inverted signs. Recipe "lr" (the first design): plain logistic regression
(lbfgs, C=1). Both: Platt calibration fitted on the out-of-fold logits (a sigmoid over a*logit + b), folded back into
one linear model, so each feature's contribution stays exact. From 500 labels an isotonic mapping replaces Platt.

Evaluation rows: with an audit sample, metrics and promotion use only the decided audit items (a random sample of what
was suggested, so not biased by the review order); training always uses every decision.

Fair comparison: per fold, the challenger trains on the fold's training part; an "lr" champion trains on the same
training part but only on decisions it had (decidedAt <= its cutoff); a cold-start champion needs no training.
Both are scored on the same held-out families.
"""
import math
from dataclasses import dataclass

import numpy as np
from scipy.optimize import minimize
from sklearn.isotonic import IsotonicRegression
from sklearn.linear_model import LogisticRegression

from regbridge_ai.learn.dataset import Dataset, now_utc
from regbridge_ai.learn.evaluate import choose_threshold, group_folds, metrics
from regbridge_ai.rank.features import FEATURE_SCHEMA, FEATURES
from regbridge_ai.rank.model import LinearModel

ISOTONIC_FROM = 500
C = 1.0
PRIOR_STRENGTH = 10.0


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


def _raw(anchor: LinearModel) -> tuple[np.ndarray, float]:
    """The anchor as coefficients on raw features: logit = r0 + r . x."""
    r = np.array(anchor.coef) / np.array(anchor.scale)
    return r, anchor.intercept - float(r @ np.array(anchor.mean))


def fit_anchored(x: np.ndarray, y: np.ndarray, anchor: LinearModel,
                 strength: float = PRIOR_STRENGTH) -> tuple[np.ndarray, np.ndarray, np.ndarray, float]:
    """Corrections w, b on top of the anchor's logit (L2 on w), returned as one model on standardised features:
    (mean, scale, coef, intercept) with logit = intercept + coef . z, z = (x - mean) / scale."""
    mean = x.mean(axis=0)
    scale = x.std(axis=0)
    scale[scale == 0] = 1.0
    z = (x - mean) / scale
    r, r0 = _raw(anchor)
    offset = r0 + x @ r

    def loss(params):
        w, b = params[:-1], params[-1]
        t = offset + b + z @ w
        p = 1.0 / (1.0 + np.exp(-t))
        value = np.sum(np.logaddexp(0.0, t) - y * t) + 0.5 * strength * (w @ w)
        g = p - y
        return value, np.append(z.T @ g + strength * w, g.sum())

    result = minimize(loss, np.zeros(x.shape[1] + 1), jac=True, method="L-BFGS-B", options={"maxiter": 5000})
    w, b = result.x[:-1], float(result.x[-1])
    return mean, scale, w + r * scale, b + r0 + float(r @ mean)


def fit(recipe: str, x: np.ndarray, y: np.ndarray, anchor: LinearModel | None):
    return fit_anchored(x, y, anchor) if recipe == "anchored" else fit_lr(x, y)


def _platt(z: np.ndarray, y: np.ndarray) -> tuple[float, float]:
    if len(set(y.tolist())) < 2:
        return 1.0, 0.0
    lr = LogisticRegression(C=1e6, solver="lbfgs", max_iter=5000)
    lr.fit(z.reshape(-1, 1), y)
    return float(lr.coef_[0][0]), float(lr.intercept_[0])


def _sigmoid(z: np.ndarray) -> np.ndarray:
    return 1.0 / (1.0 + np.exp(-z))


def oof_logits(data: Dataset, folds, cutoff: str | None = None, recipe: str = "lr",
               anchor: LinearModel | None = None) -> np.ndarray:
    """Out-of-fold logits of a recipe; with a cutoff, each fold trains only on decisions up to it. With no training
    data a fold falls back to the anchor (anchored) or to a neutral 0 (lr)."""
    z = np.zeros(len(data.y))
    decided = np.array([r.decided_at for r in data.rows])
    for train, test in folds:
        if cutoff is not None:
            train = train[decided[train] <= cutoff]
        if len(train) == 0:
            z[test] = [anchor.logit(v) for v in data.x[test]] if recipe == "anchored" else 0.0
            continue
        z[test] = _logits(data.x[test], fit(recipe, data.x[train], data.y[train], anchor))
    return z


def calibrated(z: np.ndarray, y: np.ndarray) -> tuple[np.ndarray, tuple[float, float] | None, list | None]:
    """Held-out probabilities plus the calibration that produced them (Platt, or isotonic from 500 labels)."""
    if len(y) >= ISOTONIC_FROM and len(set(y.tolist())) == 2:
        iso = IsotonicRegression(out_of_bounds="clip", y_min=0.0, y_max=1.0).fit(z, y)
        return iso.predict(z), None, [iso.X_thresholds_.tolist(), iso.y_thresholds_.tolist()]
    a, b = _platt(z, y)
    return _sigmoid(a * z + b), (a, b), None


def train_challenger(data: Dataset, number: int, embedder_name: str, target_precision: float,
                     recipe: str = "lr", anchor: LinearModel | None = None,
                     evaluate_on: np.ndarray | None = None) -> Evaluation:
    """evaluate_on: the rows (a boolean mask) the metrics and threshold use, e.g. the audit items; default all."""
    mask = np.ones(len(data.y), dtype=bool) if evaluate_on is None else evaluate_on
    folds = group_folds(data.groups)
    z = oof_logits(data, folds, recipe=recipe, anchor=anchor)
    p, platt, iso = calibrated(z, data.y)
    threshold, reached = choose_threshold(p[mask], data.y[mask], target_precision)
    mean, scale, coef, intercept = fit(recipe, data.x, data.y, anchor)
    if platt:
        a, b = platt
        coef, intercept = coef * a, intercept * a + b
    model = LinearModel(
        version=f"{number}+{recipe}.{embedder_name}.{FEATURE_SCHEMA}", features=list(FEATURES),
        mean=[round(float(v), 8) for v in mean], scale=[round(float(v), 8) for v in scale],
        coef=[round(float(v), 8) for v in coef], intercept=round(float(intercept), 8), threshold=threshold,
        trained_on=data.data_kind, recipe=recipe, cutoff=max((r.decided_at for r in data.rows), default=None),
        isotonic=iso)
    return Evaluation(model, p, metrics(p[mask], data.y[mask], threshold), reached)


def evaluate_champion(champion: LinearModel, data: Dataset, anchor: LinearModel | None = None,
                      evaluate_on: np.ndarray | None = None) -> Evaluation:
    """The champion's held-out performance on the same folds (see the module comment)."""
    mask = np.ones(len(data.y), dtype=bool) if evaluate_on is None else evaluate_on
    if champion.recipe == "cold":
        p = np.array([champion.probability(x) for x in data.x])
    else:
        z = oof_logits(data, group_folds(data.groups), cutoff=champion.cutoff, recipe=champion.recipe, anchor=anchor)
        p, _, _ = calibrated(z, data.y)
    return Evaluation(None, p, metrics(p[mask], data.y[mask], champion.threshold), True)


__all__ = ["Evaluation", "train_challenger", "evaluate_champion", "fit_lr", "oof_logits", "calibrated", "now_utc"]
