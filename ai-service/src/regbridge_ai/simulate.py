"""SYNTHETIC SIMULATION of the learning loop on the learning-demo world (known answers), fully offline.

Each round: the champion suggests (with exploration) for the training families -> a simulated reviewer decides
`budget` pending suggestions in the chosen order, from the known answers with `noise` mistakes (a pair outside the
product's scope is rejected and recorded as not applicable) -> a challenger is trained and promoted only if better ->
the champion is measured on the HELD-OUT requirement families, which are never suggested to or reviewed by anyone.
Round 0 measures the cold start. Templated text is easier than real regulation: this shows that learning works, not
real-world accuracy.

Two designs: "fixed" (since 2026-10-17: prior-anchored training, a random 20% audit sample per run that reviewers
decide first and that alone judges promotion) and "first" (plain logistic regression, promotion judged on every
decision) - the first is kept to reproduce what the simulation found.
"""
import csv
import datetime as dt
import random
import tempfile
from dataclasses import asdict, dataclass
from pathlib import Path

import numpy as np

from regbridge_ai.backend.memory import MemoryBackend
from regbridge_ai.catalog import Catalog
from regbridge_ai.learn.dataset import AUDIT_PREFIX, build_dataset
from regbridge_ai.learn.evaluate import metrics
from regbridge_ai.learn.loop import LoopConfig, train_and_decide
from regbridge_ai.learn.registry import Registry
from regbridge_ai.rank.cold_start import cold_start_model
from regbridge_ai.rank.features import FeatureBuilder
from regbridge_ai.rank.model import LinearModel
from regbridge_ai.retrieve.embedder import Embedder
from regbridge_ai.suggest import run_bodies, suggest

BANNER = ("SYNTHETIC SIMULATION - templated text with known answers; not evidence of accuracy on real IRDAI text.")
TODAY = dt.date(2026, 11, 1)
STRATEGIES = ("uncertainty", "confidence", "random")


@dataclass
class Params:
    rounds: int = 6
    budget: int = 80
    strategy: str = "uncertainty"
    noise: float = 0.05
    held_out: float = 0.2
    seed: int = 42
    top_k: int = 3
    retrieve_k: int = 20
    exploration_share: float = 0.1
    exploration_max: int = 10
    target_precision: float = 0.8
    min_labels: int = 30
    min_per_class: int = 8
    min_gain: float = 0.01
    cold_threshold: float = 0.5
    design: str = "fixed+conflict"   # fixed+conflict (production), fixed (anchored + audit), first

    @property
    def fixed(self) -> bool:
        return self.design.startswith("fixed")

    @property
    def audit_share(self) -> float:
        return 0.2 if self.fixed else 0.0


@dataclass
class RoundResult:
    design: str
    strategy: str
    round: int
    decisions: int
    approved: int
    rejected: int
    scope_left_out: int
    champion: str
    event: str                      # cold start / promoted / kept / not enough decisions
    suggested: int                  # held-out: suggestions by the threshold rule
    precision: float | None         # held-out: share of those that are correct
    recall: float | None            # held-out: share of all correct pairs that were suggested
    conflicts_flagged: str          # held-out: true conflicts shown with a conflict flag / all true conflicts
    conflicts_shown: str            # held-out: true conflicts among the suggestions shown (any reason) / all
    average_precision: float | None  # held-out, all retrieved pairs
    brier: float | None
    ece: float | None


class Answers:
    def __init__(self, world: dict):
        self.label = {(a["requirementId"], a["artifactId"]): a["label"] for a in world["answers"]}
        self.na = {(n["requirementId"], n["productId"]) for n in world["notApplicable"]}

    def of(self, requirement_id: str, artifact_id: str, product_id: str) -> str:
        if (requirement_id, product_id) in self.na:
            return "not_applicable"
        return self.label.get((requirement_id, artifact_id), "distractor")


def split_families(world: dict, share: float, seed: int) -> set[str]:
    families = sorted({r["familyId"] for r in world["requirements"]})
    return set(random.Random(seed).sample(families, max(1, round(share * len(families)))))


def run(world: dict, embedder: Embedder, p: Params, registry_dir: Path | None = None) -> list[RoundResult]:
    hidden = split_families(world, p.held_out, p.seed)
    backend = MemoryBackend(world, hidden)
    answers = Answers(world)
    rng = random.Random(f"{p.seed}|{p.strategy}")
    with tempfile.TemporaryDirectory() as tmp:
        registry = Registry(registry_dir or Path(tmp) / "models")
        cold = cold_start_model(embedder.name, p.cold_threshold)
        relevance = cold if p.design == "fixed+conflict" else None
        held_out = _held_out_catalog(world, hidden)
        held_builder = FeatureBuilder(held_out, embedder)
        cfg = LoopConfig(recipe="anchored" if p.fixed else "lr", audit_promotion=p.fixed,
                         target_precision=p.target_precision, min_labels=p.min_labels,
                         min_per_class=p.min_per_class, min_gain=p.min_gain, seed=p.seed)
        results = [_round_result(p, 0, backend, None, cold, "cold start", held_out, held_builder, answers, relevance)]
        for r in range(1, p.rounds + 1):
            champion = registry.champion() or cold
            catalog = Catalog.build(backend.requirements(), backend.products(), backend.artifacts(),
                                    backend.mappings(), backend.confirmed_not_applicable(), TODAY)
            shown = suggest(catalog, FeatureBuilder(catalog, embedder), champion, p.top_k, p.retrieve_k,
                            exploration_share=p.exploration_share, exploration_max=p.exploration_max, seed=p.seed + r,
                            audit_share=p.audit_share, conflict_relevance=relevance)
            for body in run_bodies(shown, champion):
                backend.submit_run(body)
            _review(backend, answers, p, rng, r)
            data, _ = build_dataset(backend.training_examples(), backend.training_not_applicable(), catalog, embedder)
            outcome = train_and_decide(data, champion, cold, registry.next_number(), embedder.name, cfg)
            event = outcome.status
            if outcome.challenger is not None:
                registry.add(outcome.challenger.model, {"trained_at": f"round {r}", "labels": data.counts,
                                                        "metrics": outcome.challenger.metrics,
                                                        "data_kind": data.data_kind,
                                                        "decision": outcome.decision.reasons},
                             outcome.decision.promote)
                version = outcome.challenger.model.version
                event = f"promoted {version}" if outcome.decision.promote else \
                    f"kept ({version}: {_first_failure(outcome.decision.reasons)})"
            results.append(_round_result(p, r, backend, data, registry.champion() or cold, event, held_out,
                                         held_builder, answers, relevance))
    return results


def _first_failure(reasons: list[str]) -> str:
    failed = [r for r in reasons if not r.startswith("ok: ")]
    return (failed[0].removeprefix("FAILED: ").split(" (")[0] if failed else "?")[:60]


def _review(backend: MemoryBackend, answers: Answers, p: Params, rng: random.Random, round_no: int) -> None:
    queue = sorted(backend.pending(), key=lambda m: m["id"])
    if p.strategy == "uncertainty":
        queue.sort(key=lambda m: (abs(m["confidence"] - 0.5), m["id"]))
    elif p.strategy == "confidence":
        queue.sort(key=lambda m: (-m["confidence"], m["id"]))
    else:
        rng.shuffle(queue)
    # audit items first (in practice: reviewers filter the queue by the audit flag), then the chosen order
    queue.sort(key=lambda m: not any(f.startswith(AUDIT_PREFIX) for f in m["flags"]))
    start = dt.datetime(2026, 11, 1, tzinfo=dt.UTC) + dt.timedelta(days=round_no)
    for i, m in enumerate(queue[:p.budget]):
        product = backend.product_of(m["artifactId"])
        truth = answers.of(m["requirementId"], m["artifactId"], product)
        at = (start + dt.timedelta(seconds=i)).strftime("%Y-%m-%dT%H:%M:%SZ")
        if truth == "not_applicable":
            backend.decide(m["id"], "rejected", at)
            backend.record_not_applicable(m["requirementId"], product)
            continue
        approve = truth == "correct"
        if rng.random() < p.noise:
            approve = not approve          # a reviewer's mistake
        backend.decide(m["id"], "approved" if approve else "rejected", at)


def _held_out_catalog(world: dict, hidden: set[str]) -> Catalog:
    reqs = [r for r in world["requirements"] if r["familyId"] in hidden]
    return Catalog.build(reqs, world["products"], world["artifacts"], [], [], TODAY)


def _round_result(p: Params, r: int, backend: MemoryBackend, data, model: LinearModel, event: str,
                  held_out: Catalog, builder: FeatureBuilder, answers: Answers,
                  relevance: LinearModel | None = None) -> RoundResult:
    probs, labels = [], []
    for req in held_out.requirements:
        for prod in held_out.products:
            for c in builder.candidates(req, prod, p.retrieve_k):
                probs.append(model.probability(builder.vector(c)))
                labels.append(int(answers.of(req.id, c.artifact.id, prod.id) == "correct"))
    m = metrics(np.array(probs), np.array(labels), model.threshold)
    shown = suggest(held_out, builder, model, p.top_k, p.retrieve_k, conflict_relevance=relevance)
    regular = [s for s in shown if s.reason == "threshold"]
    truth = [answers.of(s.candidate.requirement.id, s.candidate.artifact.id, s.candidate.product.id) for s in regular]
    all_correct = {(a["requirementId"], a["artifactId"]) for a in backend.world["answers"]
                   if a["label"] == "correct" and a["requirementId"] in {q.id for q in held_out.requirements}}
    all_conflicts = {(a["requirementId"], a["artifactId"]) for a in backend.world["answers"]
                     if a["label"] == "conflict" and a["requirementId"] in {q.id for q in held_out.requirements}}
    flagged = {(s.candidate.requirement.id, s.candidate.artifact.id) for s in shown
               if any(f.split(":")[0].endswith("mismatch") for f in s.flags)}
    shown_pairs = {(s.candidate.requirement.id, s.candidate.artifact.id) for s in shown}
    counts = data.counts if data is not None else {"total": 0, "positive": 0, "negative": 0, "left_out_scope": 0}
    hits = sum(t == "correct" for t in truth)
    return RoundResult(
        p.design, p.strategy, r, counts["total"], counts["positive"], counts["negative"], counts["left_out_scope"],
        model.version, event, len(regular), round(hits / len(regular), 4) if regular else None,
        round(hits / len(all_correct), 4) if all_correct else None,
        f"{len(flagged & all_conflicts)}/{len(all_conflicts)}", f"{len(shown_pairs & all_conflicts)}/{len(all_conflicts)}",
        m["average_precision"], m["brier"], m["ece"])


COLUMNS = ("| order | round | decisions (+/-) | champion | event | suggested | precision | recall | "
           "conflicts flagged | conflicts shown | AP | Brier | ECE |")


def table(results: list[RoundResult]) -> list[str]:
    lines = [COLUMNS, "|---|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for r in results:
        lines.append(f"| {r.strategy} | {r.round} | {r.decisions} ({r.approved}/{r.rejected}) | {r.champion} | "
                     f"{r.event} | {r.suggested} | {_f(r.precision)} | {_f(r.recall)} | {r.conflicts_flagged} | "
                     f"{r.conflicts_shown} | "
                     f"{_f(r.average_precision)} | {_f(r.brier)} | {_f(r.ece)} |")
    return lines


def write_csv(results: list[RoundResult], path: Path) -> None:
    rows = [asdict(r) for r in results]
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


def write_reports(results: list[RoundResult], out: Path, p: Params, world_path: str, embedder_name: str) -> Path:
    out.mkdir(parents=True, exist_ok=True)
    write_csv(results, out / "simulation.csv")
    lines = ["# Learning simulation", "", f"**{BANNER}**", "",
             f"World: `{world_path}`; design {p.design}; embedder {embedder_name}; held-out share {p.held_out}; "
             f"rounds {p.rounds}; budget {p.budget} decisions per round; reviewer noise {p.noise}; seed {p.seed}.", "",
             HELD_OUT_NOTE, "", *table(results)]
    (out / "simulation.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    return out / "simulation.md"


HELD_OUT_NOTE = ("Held-out columns are measured on requirement families nobody reviewed. precision/recall: the "
                 "suggestions a reviewer would see (threshold rule) against all correct pairs; conflicts flagged: true "
                 "conflicts shown with a mismatch flag; conflicts shown: true conflicts among all suggestions shown "
                 "(any reason); AP, Brier, ECE: every retrieved pair.")


def _f(v) -> str:
    return "-" if v is None else f"{v:.3f}"
