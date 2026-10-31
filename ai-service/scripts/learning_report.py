"""Writes simulation-output/simulation.md: the pre-registered learning simulation (notes P.5, 2026-10-17).

  (1) easy world, first design  - reproduces what the first run found
  (2) hard world, first design
  (3) hard world, fixed design (A audit sample + B prior-anchored training)
each with the three review orders, 6 rounds x 80 decisions, 5% reviewer noise, 20% held-out families, seed 42.
  (5, added 2026-10-31) the gold evaluation: the production design on the gold world (the hard world + several right
      artifacts per duty and near-copies, D5 / D6), every model version ranked against the known answers
Uses the real embedding model from the cache (offline). Numbers are reported as measured.

    python scripts/learning_report.py
"""
import importlib.util
import json
import os
import sys
import tempfile
import time
from pathlib import Path

os.environ.setdefault("HF_HUB_OFFLINE", "1")

from regbridge_ai import simulate as sim  # noqa: E402
from regbridge_ai.learn import gold  # noqa: E402
from regbridge_ai.retrieve.embedder import FastEmbedEmbedder  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
DEMO = ROOT.parent / "docs" / "synthetic-data"
OUT = ROOT / "simulation-output"
SECTIONS = [("easy", "first", "1. Easy world, first design (before the fix)"),
            ("hard", "first", "2. Hard world, first design (before the fix)"),
            ("hard", "fixed", "3. Hard world, fixed design (A audit sample + B prior-anchored training)"),
            ("hard", "fixed+conflict", "4. Hard world, fixed design + conflict rule on cold-start relevance")]


def demo_worlds() -> dict[str, dict]:
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("learning_demo", DEMO / "learning_demo.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    hard = json.loads((DEMO / "learning-demo.json").read_text(encoding="utf-8"))
    assert hard == module.build(seed=hard["seed"]), "learning-demo.json is not the generator's output"
    multi = json.loads((DEMO / "learning-demo-gold.json").read_text(encoding="utf-8"))
    assert multi == module.build(seed=hard["seed"], multi=True), "learning-demo-gold.json is not the generator's output"
    return {"hard": hard, "easy": module.build(seed=hard["seed"], hard=False), "gold": multi}


def summary(results: list[sim.RoundResult]) -> list[str]:
    lines = ["| order | promotions | held-out AP round 0 -> 6 | precision 0 -> 6 | recall 0 -> 6 | "
             "Brier 0 -> 6 | worst AP of any round | conflicts shown 0 -> 6 (fewest) |",
             "|---|---|---|---|---|---|---|---|"]
    for strategy in sim.STRATEGIES:
        rows = [r for r in results if r.strategy == strategy]
        first, last = rows[0], rows[-1]
        promotions = sum(r.event.startswith("promoted") for r in rows)
        lines.append(f"| {strategy} | {promotions} | {sim._f(first.average_precision)} -> "
                     f"{sim._f(last.average_precision)} | {sim._f(first.precision)} -> {sim._f(last.precision)} | "
                     f"{sim._f(first.recall)} -> {sim._f(last.recall)} | {sim._f(first.brier)} -> {sim._f(last.brier)} "
                     f"| {sim._f(min(r.average_precision for r in rows))} | {first.conflicts_shown} -> "
                     f"{last.conflicts_shown} ({min((r.conflicts_shown for r in rows), key=lambda v: int(v.split('/')[0]))}) |")
    return lines


def main() -> None:
    worlds = demo_worlds()
    embedder = FastEmbedEmbedder("BAAI/bge-small-en-v1.5", str(ROOT / ".cache"), 4)
    params = sim.Params()
    started = time.time()
    lines = ["# Learning simulation - RegBridge AI service", "", f"**{sim.BANNER}**", "",
             "Pre-registered on 2026-10-17 before these runs: runs 1-3 (notes P.5: the fix A, B, the harder world "
             "D1-D4, this report plan) and run 4 (notes P.6: the conflict rule). Nothing was tuned after seeing "
             "results; runs 1-3 are re-run by the same script and reproduce the earlier numbers.", "",
             f"Parameters: {params.rounds} rounds x {params.budget} reviewer decisions, reviewer noise {params.noise}, "
             f"held-out share {params.held_out} of the 60 requirement families (never suggested to or reviewed by "
             f"anyone), seed {params.seed}, embedder {embedder.name}, top {params.top_k} per cell, exploration "
             f"{params.exploration_share} (at least 1, at most {params.exploration_max}), promotion: >= "
             f"{params.min_labels} decisions with >= {params.min_per_class} of each, AP +{params.min_gain}, 80% "
             "bootstrap wins, Brier and precision guards.", "",
             "Review orders: uncertainty (closest to p = 0.5 first, the queue's `uncertainty` sort), confidence "
             "(highest first), random. Fixed design: reviewers decide the run's audit items first (in practice a "
             "queue filter on the audit flag - not in the backend yet).", "",
             "Worlds: easy = the first learning demo; hard = + word-overlap decoys, vocabulary paraphrases, "
             "artifact-type traps, conflict share 0.30.", "", sim.HELD_OUT_NOTE, ""]
    for world_name, design, title in SECTIONS:
        results = []
        for strategy in sim.STRATEGIES:
            p = sim.Params(strategy=strategy, design=design)
            results += sim.run(worlds[world_name], embedder, p)
            print(f"{title} / {strategy}: done ({time.time() - started:.0f} s)", flush=True)
        sim.write_csv(results, OUT / f"simulation-{world_name}-{design}.csv")
        lines += [f"## {title}", "", *summary(results), "", "<details><summary>Every round</summary>", "",
                  *sim.table(results), "", "</details>", ""]
    with tempfile.TemporaryDirectory() as tmp:
        report = gold.evaluate(worlds["gold"], embedder, sim.Params(design="fixed+conflict"), Path(tmp) / "models")
    print(f"5. gold evaluation: done ({time.time() - started:.0f} s)", flush=True)
    lines += ["## 5. Gold evaluation: every model version ranked against the known answers", "",
              "Added 2026-10-31 (not part of the 2026-10-17 pre-registration). The production design (fixed + "
              "conflict rule, uncertainty order) on the gold world: the hard world plus D5, a Customer Information "
              "Sheet per product restating 40% of its implemented duties (a second right artifact), and D6, "
              "near-copies of right clauses in branch practice notes (a laxer figure: a conflict to reject; or "
              "limited to another line: a distractor). Each model version is scored on the held-out families. P@k: "
              "correct among a cell's top k candidates / k; R@5: correct among the top 5 / all correct artifacts of "
              "the cell. Approved, shown: the suggestions the model would show that a correct reviewer approves, by "
              "confidence. Correct above / below threshold: every retrieved candidate, split at the model's own "
              "threshold (below = what it hides).", "", *gold.lines(report), ""]
    lines += [f"_Generated by `ai-service/scripts/learning_report.py` in {time.time() - started:.0f} s._"]
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "simulation.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"wrote {OUT / 'simulation.md'}")


if __name__ == "__main__":
    main()
