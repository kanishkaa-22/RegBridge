"""SYNTHETIC gold evaluation: every model version ranked against a learning-demo world's known answers.

Runs the production simulation (simulate.run) with its registry kept, then scores the cold start and every registered
version (champion, retired, rejected challengers) on the HELD-OUT requirement families only: nobody suggested them to
or reviewed them by the simulated reviewer, so they measure what a model learned, not what it was shown.

Definitions. A query is one held-out requirement x product cell with at least one correct artifact (a cell where the
duty is not applicable, or that the product leaves as a gap, is no query). Its candidates are the retrieved artifacts
(as for a real suggestion), ranked by the model's probability.
  precision@k  correct among the top k / k, averaged over queries
  recall@k     correct among the top k / all correct artifacts of the cell (retrieved or not), averaged over queries
  approval rate at a confidence split: share of the suggestions the model would show (its threshold rule and the
               conflict rule) that a correct reviewer approves (gold label "correct"), at or above / below the split
  above / below the model's own threshold: the same over every retrieved candidate, split at the model's threshold
               (above = what its threshold rule would show; below = what it hides, so a high share there is missed work)
Templated text is easier than real regulation: these numbers show how the models compare, not real-world accuracy.
"""
from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from regbridge_ai import simulate as sim
from regbridge_ai.learn.evaluate import metrics
from regbridge_ai.rank.cold_start import cold_start_model
from regbridge_ai.rank.features import FeatureBuilder
from regbridge_ai.rank.model import LinearModel
from regbridge_ai.retrieve.embedder import Embedder
from regbridge_ai.suggest import suggest


def precision_at_k(ranked: list[str], correct: set[str], k: int) -> float:
    """Correct among the first k / k (a list shorter than k counts its missing places as wrong)."""
    return sum(item in correct for item in ranked[:k]) / k


def recall_at_k(ranked: list[str], correct: set[str], k: int) -> float:
    """Correct among the first k / all correct; 0 for a cell without a correct item would be meaningless: refused."""
    if not correct:
        raise ValueError("recall needs at least one correct item")
    return sum(item in correct for item in ranked[:k]) / len(correct)


@dataclass
class Share:
    approved: int = 0
    total: int = 0

    def add(self, approved: bool) -> None:
        self.approved += int(approved)
        self.total += 1

    def text(self) -> str:
        return f"{self.approved / self.total:.1%} ({self.approved} of {self.total})" if self.total else "- (none)"


def split_share(confidences: list[float], approved: list[bool], split: float) -> tuple[Share, Share]:
    """(at or above split, below split): how many of each band a correct reviewer approves."""
    high, low = Share(), Share()
    for confidence, ok in zip(confidences, approved, strict=True):
        (high if confidence >= split else low).add(ok)
    return high, low


@dataclass
class ModelScore:
    version: str
    status: str                 # cold start / champion / retired / rejected
    trained: str
    threshold: float
    precision_at_1: float
    precision_at_3: float
    recall_at_5: float
    average_precision: float | None
    brier: float | None
    shown_high: Share           # suggestions shown, confidence >= the split
    shown_low: Share
    above_threshold: Share      # every retrieved candidate, p >= the model's threshold
    below_threshold: Share


@dataclass
class GoldReport:
    rounds: list[sim.RoundResult]
    entries: list[dict]         # the registry, with each challenger's promotion decision
    scores: list[ModelScore]
    families: int
    queries: int
    correct_pairs: int
    multi_answer_queries: int
    split: float


def evaluate(world: dict, embedder: Embedder, params: sim.Params, registry_dir: Path, split: float = 0.8) -> GoldReport:
    if world.get("synthetic") is not True:
        raise ValueError("the gold evaluation only runs on a SYNTHETIC learning-demo world")
    rounds = sim.run(world, embedder, params, registry_dir)
    hidden = sim.split_families(world, params.held_out, params.seed)
    held_out = sim._held_out_catalog(world, hidden)
    builder = FeatureBuilder(held_out, embedder)
    answers = sim.Answers(world)
    product_of = {a["id"]: a["productId"] for a in world["artifacts"]}
    held_ids = {r.id for r in held_out.requirements}
    correct: dict[tuple[str, str], set[str]] = {}
    for a in world["answers"]:
        cell = (a["requirementId"], product_of[a["artifactId"]])
        if a["label"] == "correct" and a["requirementId"] in held_ids and cell not in answers.na:
            correct.setdefault(cell, set()).add(a["artifactId"])
    candidates = {(req.id, prod.id): builder.candidates(req, prod, params.retrieve_k)
                  for req in held_out.requirements for prod in held_out.products}
    cold = cold_start_model(embedder.name, params.cold_threshold)
    file = registry_dir / "registry.json"
    entries = json.loads(file.read_text(encoding="utf-8"))["versions"] if file.exists() else []
    models = [("cold start", "-", cold)] + [(e["status"], e["trained_at"], LinearModel.load(registry_dir / e["file"]))
                                            for e in entries]
    scores = []
    for status, trained, model in models:
        p1, p3, r5 = [], [], []
        for cell, right in correct.items():
            ranked = [c.artifact.id for c in sorted(candidates[cell], key=lambda c: -model.probability(builder.vector(c)))]
            p1.append(precision_at_k(ranked, right, 1))
            p3.append(precision_at_k(ranked, right, 3))
            r5.append(recall_at_k(ranked, right, 5))
        shown = suggest(held_out, builder, model, params.top_k, params.retrieve_k, conflict_relevance=cold)
        high, low = split_share([s.confidence for s in shown],
                                [answers.of(s.candidate.requirement.id, s.candidate.artifact.id,
                                            s.candidate.product.id) == "correct" for s in shown], split)
        everything = [c for cs in candidates.values() for c in cs]
        probabilities = [model.probability(builder.vector(c)) for c in everything]
        labels = [answers.of(c.requirement.id, c.artifact.id, c.product.id) == "correct" for c in everything]
        above, below = split_share(probabilities, labels, model.threshold)
        m = metrics(np.array(probabilities), np.array(labels, dtype=int), model.threshold)
        scores.append(ModelScore(model.version, status, trained, model.threshold, float(np.mean(p1)),
                                 float(np.mean(p3)), float(np.mean(r5)), m["average_precision"], m["brier"], high, low,
                                 above, below))
    return GoldReport(rounds, entries, scores, len(hidden), len(correct), sum(len(v) for v in correct.values()),
                      sum(len(v) > 1 for v in correct.values()), split)


def lines(report: GoldReport) -> list[str]:
    """The report as Markdown tables (the CLI prints them; learning_report.py writes them into simulation.md)."""
    out = [f"Held out: {report.families} requirement families nobody reviewed; {report.queries} requirement x product "
           f"cells with at least one correct artifact ({report.multi_answer_queries} with more than one), "
           f"{report.correct_pairs} correct pairs.", "",
           f"| version | status | trained | P@1 | P@3 | R@5 | AP | Brier | threshold | approved, shown, confidence "
           f">= {report.split} | approved, shown, < {report.split} | correct above threshold | correct below "
           "threshold (missed) |",
           "|---|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for s in report.scores:
        out.append(f"| {s.version} | {s.status} | {s.trained} | {s.precision_at_1:.3f} | {s.precision_at_3:.3f} | "
                   f"{s.recall_at_5:.3f} | {sim._f(s.average_precision)} | {sim._f(s.brier)} | {s.threshold:.3f} | "
                   f"{s.shown_high.text()} | {s.shown_low.text()} | {s.above_threshold.text()} | "
                   f"{s.below_threshold.text()} |")
    out += ["", "Champion against challengers (each promotion decision, judged on the decided audit sample, "
                "out-of-fold):", "", "| version | status | trained | decisions | AP | Brier | precision at "
                "threshold | decision |", "|---|---|---|---|---|---|---|---|"]
    for e in report.entries:
        m = e["metrics"]
        failed = [r.removeprefix("FAILED: ") for r in e.get("decision", []) if r.startswith("FAILED")]
        decision = "promoted" if e["status"] in ("champion", "retired") else "kept the champion: " + "; ".join(failed)
        out.append(f"| {e['version']} | {e['status']} | {e['trained_at']} | {e['labels']['total']} | "
                   f"{m.get('average_precision')} | {m.get('brier')} | {m.get('precision')} | {decision} |")
    return out
