"""One learning step, shared by `regbridge-ai train` and the simulation: train a challenger on every decision, score
it and the champion on the same held-out folds, and decide on the evaluation rows only - the decided audit items
(a random sample of what was suggested) when the audit sample is used, otherwise every decision (the first design)."""
from dataclasses import dataclass

import numpy as np

from regbridge_ai.learn.dataset import Dataset
from regbridge_ai.learn.promote import Decision, decide
from regbridge_ai.learn.train import Evaluation, evaluate_champion, train_challenger
from regbridge_ai.rank.model import LinearModel


@dataclass(frozen=True)
class LoopConfig:
    recipe: str = "anchored"          # anchored (prior = cold start) or lr (the first design)
    audit_promotion: bool = True      # judge promotion on decided audit items only
    target_precision: float = 0.8
    min_labels: int = 30
    min_per_class: int = 8
    min_gain: float = 0.01
    seed: int = 42


@dataclass
class Outcome:
    status: str                        # not enough decisions / promoted / kept
    challenger: Evaluation | None = None
    champion: Evaluation | None = None
    decision: Decision | None = None
    evaluation_rows: dict | None = None


def train_and_decide(data: Dataset, champion: LinearModel, anchor: LinearModel, number: int, embedder_name: str,
                     cfg: LoopConfig) -> Outcome:
    counts = data.counts
    if counts["groups"] < 2 or counts["positive"] == 0 or counts["negative"] == 0:
        return Outcome("not enough decisions")
    mask = data.audit if cfg.audit_promotion else np.ones(len(data.y), dtype=bool)
    rows = {"kind": "audit" if cfg.audit_promotion else "all", "total": int(mask.sum()),
            "positive": int(data.y[mask].sum()), "negative": int(mask.sum() - data.y[mask].sum())}
    challenger = train_challenger(data, number, embedder_name, cfg.target_precision, cfg.recipe, anchor, mask)
    old = evaluate_champion(champion, data, anchor, mask)
    verdict = decide(rows, challenger.metrics, old.metrics, data.groups[mask], data.y[mask],
                     challenger.oof_probabilities[mask], old.oof_probabilities[mask], cfg.min_labels,
                     cfg.min_per_class, cfg.min_gain, cfg.seed, what=f"{rows['kind']} decisions")
    return Outcome("promoted" if verdict.promote else "kept", challenger, old, verdict, rows)
