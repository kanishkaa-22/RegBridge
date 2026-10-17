"""The ranker: a linear model over the explainable features, giving the probability that a reviewer approves the
pair (addresses the requirement and complies). Stored as JSON (no pickle: loading a model never runs code).
Each feature's contribution is exact: coefficient x standardised value."""
import json
import math
from dataclasses import asdict, dataclass
from pathlib import Path

import numpy as np

MODEL_NAME = "regbridge-ranker"


@dataclass
class LinearModel:
    version: str                 # e.g. "0+cold.bge-small.f1"
    features: list[str]
    mean: list[float]
    scale: list[float]
    coef: list[float]
    intercept: float
    threshold: float             # suggest from this probability up
    trained_on: str = "none"     # data kind of the training data: none / synthetic / real
    recipe: str = "cold"         # how it was made: cold (hand-set) / lr (logistic regression + Platt calibration)
    cutoff: str | None = None    # the latest decision (decidedAt, UTC) it was trained on
    isotonic: list[list[float]] | None = None   # [[logits...], [probabilities...]] once there are >= 500 labels

    def logit(self, x: np.ndarray) -> float:
        z = (x - np.array(self.mean)) / np.array(self.scale)
        return float(self.intercept + z @ np.array(self.coef))

    def probability(self, x: np.ndarray) -> float:
        z = self.logit(x)
        if self.isotonic:
            return float(np.interp(z, self.isotonic[0], self.isotonic[1]))
        return 1.0 / (1.0 + math.exp(-z))

    def contributions(self, x: np.ndarray) -> dict[str, float]:
        z = (x - np.array(self.mean)) / np.array(self.scale)
        return {f: float(c * v) for f, c, v in zip(self.features, self.coef, z)}

    def to_json(self) -> str:
        return json.dumps(asdict(self), indent=2)

    @classmethod
    def from_json(cls, text: str) -> "LinearModel":
        return cls(**json.loads(text))

    def save(self, path: Path) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(self.to_json(), encoding="utf-8")

    @classmethod
    def load(cls, path: Path) -> "LinearModel":
        return cls.from_json(path.read_text(encoding="utf-8"))
