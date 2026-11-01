"""regbridge-ai: suggest mappings (dry run or submit), explain one pair, train and evaluate model versions, list
them, propose a regulation document's sections, download the embedding model."""
import argparse
import hashlib
import json
import random
import sys
import tempfile
from collections import Counter, defaultdict
from pathlib import Path

from regbridge_ai.backend.client import BackendClient, BackendError
from regbridge_ai.catalog import Catalog, today_in_india
from regbridge_ai.config import EnvironmentMismatch, Settings, check_environment, load_settings
from regbridge_ai.flags import check_scope
from regbridge_ai.learn.active import EXPLORATION_FLAG
from regbridge_ai.learn import gold
from regbridge_ai.learn.dataset import AUDIT_PREFIX, EXPLORATION_PREFIX, MixedDataKindError, build_dataset, now_utc
from regbridge_ai.learn.loop import LoopConfig, train_and_decide
from regbridge_ai.learn.registry import DataKindMismatch, Registry, check_data_kind
from regbridge_ai.rank.cold_start import cold_start_model
from regbridge_ai.rank.features import FeatureBuilder
from regbridge_ai.rank.model import LinearModel
from regbridge_ai.rationale import build_rationale
from regbridge_ai.retrieve.embedder import FastEmbedEmbedder
from regbridge_ai.sections import context_text, coverage as section_coverage, import_body, split as split_sections
from regbridge_ai import crosscheck
from regbridge_ai import simulate as simulation
from regbridge_ai.simulate import STRATEGIES
from regbridge_ai.suggest import Suggestion, _flags, run_bodies, suggest

DEMO_WORLD = Path(__file__).resolve().parents[3] / "docs" / "synthetic-data" / "learning-demo.json"
GOLD_WORLD = DEMO_WORLD.with_name("learning-demo-gold.json")

assert EXPLORATION_FLAG.startswith(EXPLORATION_PREFIX)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="regbridge-ai", description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    s = sub.add_parser("suggest", help="score every requirement x product and submit (or print) suggestions")
    s.add_argument("--dry-run", action="store_true", help="print the suggestions, submit nothing")
    s.add_argument("--include-existing", action="store_true",
                   help="also show pairs that already have a mapping (and not-applicable cells); implies --dry-run")
    s.add_argument("--product", help="only this product code, e.g. SYN-CGL")
    s.add_argument("--json", action="store_true", help="print the run bodies as JSON")
    e = sub.add_parser("explain", help="features, flags and rationale of one requirement x artifact pair")
    e.add_argument("requirement_id")
    e.add_argument("artifact_id")
    t = sub.add_parser("train", help="train a challenger on reviewer decisions; promote it only if it beats the champion")
    t.add_argument("--dry-run", action="store_true", help="report only; don't save the challenger")
    v = sub.add_parser("evaluate", help="held-out metrics per model version, live precision per version, scope flags; "
                                        "--gold: SYNTHETIC ranking metrics against a demo world's known answers")
    v.add_argument("--gold", action="store_true", help="run the simulation on a SYNTHETIC demo world (no backend) and "
                                                      "score every model version against its known answers: P@1, P@3, "
                                                      "R@5, approval rate by confidence, champion vs challengers")
    v.add_argument("--world", default=str(GOLD_WORLD), help="with --gold: the demo world (default learning-demo-gold.json)")
    v.add_argument("--band", type=float, default=0.8, help="with --gold: the confidence split (default 0.8)")
    v.add_argument("--rounds", type=int, default=6, help="with --gold: simulation rounds (default 6)")
    v.add_argument("--budget", type=int, default=80, help="with --gold: reviewer decisions per round (default 80)")
    sub.add_parser("models", help="list the model versions")
    m = sub.add_parser("simulate", help="SYNTHETIC offline simulation of the learning loop on the learning-demo world")
    m.add_argument("--world", default=str(DEMO_WORLD), help="learning-demo JSON (generate_synthetic.py --learning-demo)")
    m.add_argument("--rounds", type=int, default=6)
    m.add_argument("--budget", type=int, default=80, help="reviewer decisions per round")
    m.add_argument("--strategy", choices=[*STRATEGIES, "all"], default="uncertainty",
                   help="review order: uncertainty (closest to 0.5 first), confidence (highest first), random, or all")
    m.add_argument("--noise", type=float, default=0.05, help="share of reviewer mistakes")
    m.add_argument("--held-out", type=float, default=0.2, help="share of requirement families never reviewed")
    m.add_argument("--design", choices=["fixed+conflict", "fixed", "first"], default="fixed+conflict",
                   help="fixed+conflict: anchored training + audit sample + conflict rule on cold-start relevance "
                        "(default, as in production); fixed: without that conflict rule; first: the original design")
    m.add_argument("--out", default="simulation-output", help="folder for simulation.md and simulation.csv")
    p = sub.add_parser("propose-sections", help="proposed sections of a stored regulation document (printed; with "
                                            "--submit, created as an import batch for a reviewer to decide)")
    p.add_argument("document_id")
    p.add_argument("--from-page", type=int, help="first page to read (e.g. where the English version's chapters start)")
    p.add_argument("--to-page", type=int, help="last page to read")
    p.add_argument("--json", action="store_true", help="print the proposals and the text coverage as JSON")
    p.add_argument("--sample", type=int, default=0, help="also print N randomly chosen proposals in full, to check by "
                                                          "hand against the PDF")
    p.add_argument("--seed", type=int, help="seed of the random sample (printed with it; default: a new one)")
    p.add_argument("--pdf", help="the same PDF, locally: cross-check every proposed word against pdftotext's text of "
                                 "those pages (an independent extraction); warnings become the sections' maker notes")
    p.add_argument("--pdftotext", help="the pdftotext program (default: on PATH, else Git for Windows' copy)")
    p.add_argument("--submit", action="store_true", help="create the proposals as a pending import batch (origin "
                                                         "ai_suggested); a reviewer checks and confirms or rejects it")
    p.add_argument("--regulation-id", help="with --submit: the existing regulation this document is a new version of")
    p.add_argument("--regulator-code", help="with --submit, for a new regulation: its regulator's code, e.g. IRDAI")
    p.add_argument("--citation", help="new regulation: its citation (reference number)")
    p.add_argument("--title", help="new regulation: its title")
    p.add_argument("--url", help="new regulation: where it is published (http or https)")
    p.add_argument("--doc-type", help="new regulation, optional: e.g. master_circular")
    p.add_argument("--published-date", help="new regulation, optional: YYYY-MM-DD")
    p.add_argument("--effective-date", help="new regulation, optional: YYYY-MM-DD")
    sub.add_parser("download-model", help="download the embedding model into the cache (once)")
    args = parser.parse_args(argv)
    try:
        settings = load_settings()
    except FileNotFoundError as error:
        print(error, file=sys.stderr)
        return 2
    registry = Registry(settings.model_dir)
    try:
        if args.command == "download-model":
            _embedder(settings).embed(["warm-up"])
            print(f"model {settings.embedding_model} ready in {settings.model_cache_dir}")
            return 0
        if args.command == "models":
            return _models(registry)
        if args.command == "simulate":
            return _simulate(args, settings)
        if args.command == "evaluate" and args.gold:
            return _gold(args, settings)
        if settings.api_key is None or not settings.api_key.get_secret_value():
            print("REGBRIDGE_AI_API_KEY is not set: the backend answers only authenticated requests "
                  "(the service account's API key).", file=sys.stderr)
            return 2
        with BackendClient(settings.backend_url, settings.api_key.get_secret_value(), settings.http_timeout) as client:
            check_environment(settings, client.environment())
            if args.command == "propose-sections":
                return _propose_sections(client, args)
            catalog = load_catalog(client, settings.today or today_in_india())
            embedder = _embedder(settings)
            model = registry.champion() or cold_start_model(embedder.name, settings.cold_start_threshold)
            check_data_kind(model, data_kind(catalog))
            if args.command == "train":
                return _train(client, catalog, embedder, model, registry, settings, args.dry_run)
            if args.command == "evaluate":
                return _evaluate(client, catalog, registry)
            builder = FeatureBuilder(catalog, embedder)
            if args.command == "explain":
                return _explain(catalog, builder, model, args.requirement_id, args.artifact_id)
            suggestions = suggest(catalog, builder, model, settings.suggest_top_k, settings.retrieve_k,
                                  include_existing=args.include_existing, product_code=args.product,
                                  exploration_share=0.0 if args.include_existing else settings.exploration_share,
                                  exploration_max=settings.exploration_max, seed=settings.seed,
                                  audit_share=0.0 if args.include_existing else settings.audit_share,
                                  conflict_relevance=cold_start_model(embedder.name, settings.cold_start_threshold))
            bodies = run_bodies(suggestions, model)
            if args.json:
                print(json.dumps(bodies, indent=2, ensure_ascii=False))
            else:
                print_table(suggestions, model.version, catalog)
            if args.dry_run or args.include_existing:
                print("\nDry run: nothing submitted.")
                return 0
            for body in bodies:
                status, result = client.submit_run(body)
                run = result["run"]
                print(f"\nrun {run['id']}: HTTP {status}{' (replayed)' if result.get('replayed') else ''}, "
                      f"counts {run['counts']}, skipped {run['skippedByReason']}")
                for item in result.get("items") or []:
                    if item["result"] != "created":
                        print(f"  #{item['index']} skipped: {item['reason']}")
            return 0
    except BackendError as error:
        print(f"backend error: {error}", file=sys.stderr)
        return 1
    except (DataKindMismatch, MixedDataKindError, EnvironmentMismatch) as error:
        print(f"refused: {error}", file=sys.stderr)
        return 3


def _import_target(args) -> tuple[str | None, dict | None]:
    """--regulation-id (a new version) or the new regulation's fields; ValueError naming what is missing."""
    fields = {"regulatorCode": args.regulator_code, "citation": args.citation, "title": args.title, "url": args.url,
              "docType": args.doc_type, "publishedDate": args.published_date, "effectiveDate": args.effective_date}
    given = [name for name, value in fields.items() if value is not None]
    if args.regulation_id is not None:
        if given:
            raise ValueError("--regulation-id imports a new version of an existing regulation; leave out the new "
                             "regulation's fields")
        return args.regulation_id, None
    missing = [flag for flag, name in (("--regulator-code", "regulatorCode"), ("--citation", "citation"),
                                       ("--title", "title"), ("--url", "url")) if fields[name] is None]
    if missing:
        raise ValueError("--submit needs --regulation-id (a new version of an existing regulation) or a new "
                         "regulation with " + ", ".join(missing))
    return None, fields


def _propose_sections(client: BackendClient, args) -> int:
    """The splitter's proposals for a document, printed for a reviewer; with --submit, created as an ai_suggested import
    batch that a reviewer checks and decides (the AI service never confirms, rejects or cancels)."""
    target = None
    if args.submit:
        try:
            target = _import_target(args)
        except ValueError as error:
            print(error, file=sys.stderr)
            return 2
    pages = [{"page": page["pageNumber"], "text": page["text"] or ""}
             for page in client.document_pages(args.document_id, args.from_page, args.to_page)
             if page.get("textSource") != "none"]
    if not pages:
        print("The document has no extracted text in that range (not extracted, or no pages there).", file=sys.stderr)
        return 1
    proposals, notes = split_sections(pages)
    covered = section_coverage(pages, proposals)
    cross = None
    if args.pdf:
        executable = crosscheck.find_pdftotext(args.pdftotext)
        if executable is None:
            print("pdftotext not found: install poppler (or Git for Windows, which has it) or give --pdftotext",
                  file=sys.stderr)
            return 2
        pdf = Path(args.pdf)
        reference = crosscheck.Reference.of(crosscheck.pdftotext(executable, pdf, args.from_page, args.to_page))
        cross = (pdf, hashlib.sha256(pdf.read_bytes()).hexdigest(), crosscheck.check(proposals, reference))
        for warning in cross[2]:        # the reviewer sees them as the section's maker note
            next(p for p in proposals if p.section == warning.section).notes.append(warning.text())
    if args.json:
        # ASCII only (other characters escaped): the same bytes whatever code page a redirect uses
        print(json.dumps({"proposals": [proposal.__dict__ for proposal in proposals], "notes": notes,
                          "coverage": {**covered.__dict__, "share": round(covered.share, 4),
                                       "leftovers": [leftover.__dict__ for leftover in covered.leftovers]},
                          "crossCheck": None if cross is None else {
                              "pdf": str(cross[0]), "sha256": cross[1],
                              "warnings": [w.__dict__ for w in cross[2]]}},
                         indent=2, ensure_ascii=True))
        if target is None:
            return 0
    else:
        print_section_report(pages, proposals, notes, covered, args.sample, args.seed, dry_run=target is None)
        if cross is not None:
            print()
            print(f"cross-check against pdftotext ({cross[0].name}, SHA-256 {cross[1]}): "
                  f"{len(cross[2])} word(s) of the proposals are not in pdftotext's text"
                  + ("" if cross[2] else " - every word was found"))
            for warning in cross[2]:
                print(f"  {warning.section:<16} {warning.text()}")
    if target is None:
        return 0
    if not proposals:
        print("No sections proposed: nothing submitted.", file=sys.stderr)
        return 1
    batch = client.create_import(import_body(args.document_id, proposals, *target))
    checks = Counter((item.get("verbatim") or {}).get("status") or "none" for item in batch["items"])
    counts = batch["counts"]
    print(f"\nimport {batch['id']} created ({batch['status']}, {batch['origin']}): {counts['new']} new, "
          f"{counts['changed']} changed, {counts['unchanged']} unchanged; verbatim check: "
          + ", ".join(f"{status} {count}" for status, count in sorted(checks.items()))
          + f". A reviewer checks and decides it at /imports/{batch['id']}.",
          file=sys.stderr if args.json else sys.stdout)
    return 0


def print_section_report(pages: list[dict], proposals: list, notes: list[str], covered, sample: int = 0,
                         seed: int | None = None, dry_run: bool = True) -> None:
    """The proposals, the text coverage with every leftover passage, and optionally a random sample to check by hand
    against the PDF (the seed is printed, so the same sample can be drawn again)."""
    print(f"{len(proposals)} proposed sections from pages {pages[0]['page']}-{pages[-1]['page']} "
          + ("(dry run: nothing submitted)" if dry_run else "(submitting them as an import for a reviewer)"))
    for proposal in proposals:
        print(f"{proposal.section:<16} p{proposal.page:<4} {proposal.text[:90]}")
        for note in proposal.notes:
            print(f"{'':<22}note: {note}")
    for note in notes:
        print(f"note: {note}")
    print(f"\ntext coverage: {covered.share:.1%} of the text ({covered.in_sections} of {covered.total} characters, "
          f"spaces, repeated headers and footers not counted) is inside a proposed section; "
          f"{covered.in_context} characters are context (headings, cross-references, lead-ins), {covered.labels} "
          f"numbering and punctuation"
          + (f"; {covered.devanagari} characters of Devanagari lines not read" if covered.devanagari else ""))
    print(f"leftover passages (in no proposed section): {len(covered.leftovers)}")
    for leftover in covered.leftovers:
        text = leftover.text if len(leftover.text) <= 300 else leftover.text[:300] + " [...]"
        print(f"  p{leftover.page:<4} ({len(leftover.text.replace(' ', ''))} characters) {text}")
    if sample:
        seed = random.SystemRandom().randrange(10**6) if seed is None else seed
        chosen = sorted(random.Random(seed).sample(range(len(proposals)), min(sample, len(proposals))))
        print(f"\nrandom sample of {len(chosen)} proposals to check against the PDF (--sample {sample} --seed {seed}):")
        for index in chosen:
            proposal = proposals[index]
            print(f"\n{proposal.section} - page {proposal.page}")
            for piece in proposal.context:
                print(f"  context  {context_text([piece])}")
            print(f"  TEXT     {proposal.text}")


def load_catalog(client: BackendClient, today) -> Catalog:
    return Catalog.build(client.requirements(current=True), client.products(), client.artifacts(), client.mappings(),
                         client.confirmed_not_applicable(), today)


def data_kind(catalog: Catalog) -> str:
    kinds = {r.synthetic for r in catalog.requirements} | {p.synthetic for p in catalog.products}
    if len(kinds) > 1:
        raise MixedDataKindError("the backend holds synthetic and real data together")
    return "real" if kinds == {False} else "synthetic"


def _embedder(settings: Settings) -> FastEmbedEmbedder:
    return FastEmbedEmbedder(settings.embedding_model, str(settings.model_cache_dir), settings.onnx_threads)


def print_table(suggestions: list[Suggestion], version: str, catalog: Catalog) -> None:
    new = [s for s in suggestions if s.reason != "existing"]
    print(f"regbridge-ranker {version} on {catalog.today} (India): {len(new)} new suggestions"
          + (f", {len(suggestions) - len(new)} existing pairs shown" if len(new) < len(suggestions) else ""))
    print(f"{'requirement':<18} {'product':<8} {'artifact':<12} {'conf':>5}  {'reason':<11} flags")
    for s in suggestions:
        c = s.candidate
        reason = s.reason if s.reason != "existing" else f"[{c.existing}]"
        if (c.requirement.id, c.product.id) in catalog.not_applicable:
            reason += " (n/a)"
        print(f"{c.requirement.section:<18} {c.product.code:<8} {c.artifact.code + ' v' + str(c.artifact.version):<12} "
              f"{s.confidence:>5.3f}  {reason:<11} {'; '.join(s.flags)}")


# ---------------- learning ----------------

def _train(client, catalog, embedder, champion: LinearModel, registry: Registry, settings: Settings,
           dry_run: bool) -> int:
    data, _ = build_dataset(client.training_examples(), client.training_not_applicable(), catalog, embedder)
    counts = data.counts
    print(f"decisions: {counts['total']} usable ({counts['positive']} approved, {counts['negative']} rejected) in "
          f"{counts['groups']} requirement families; {counts['left_out_scope']} scope rejections left out "
          f"({data.data_kind} data)")
    print(f"champion: {champion.version} ({champion.recipe})")
    if counts["groups"] < 2 or counts["positive"] == 0 or counts["negative"] == 0:
        print("not enough decisions to train and evaluate (need both outcomes in at least 2 requirement families); "
              "the champion stays.")
        return 0
    cfg = LoopConfig(recipe=settings.recipe, audit_promotion=settings.audit_share > 0,
                     target_precision=settings.target_precision, min_labels=settings.min_labels,
                     min_per_class=settings.min_per_class, min_gain=settings.promotion_min_gain, seed=settings.seed)
    outcome = train_and_decide(data, champion, cold_start_model(embedder.name, settings.cold_start_threshold),
                               registry.next_number(), embedder.name, cfg)
    challenger, old, decision = outcome.challenger, outcome.champion, outcome.decision
    print(f"promotion judged on {outcome.evaluation_rows['kind']} decisions: {outcome.evaluation_rows['total']} "
          f"({outcome.evaluation_rows['positive']} approved, {outcome.evaluation_rows['negative']} rejected)")
    print(f"challenger: {challenger.model.version}, threshold {challenger.model.threshold} "
          f"(target precision {settings.target_precision} {'reached' if challenger.target_reached else 'NOT reached'})")
    print(_metrics_table({"champion": old.metrics, "challenger": challenger.metrics}))
    for reason in decision.reasons:
        print("  " + reason)
    print(f"decision: {'PROMOTE' if decision.promote else 'keep the champion'}"
          + (" (dry run: nothing saved)" if dry_run else ""))
    if not dry_run:
        registry.add(challenger.model, {
            "trained_at": now_utc(), "cutoff": challenger.model.cutoff, "data_kind": data.data_kind, "labels": counts,
            "metrics": challenger.metrics, "target_precision": settings.target_precision,
            "target_reached": challenger.target_reached,
            "champion": {"version": champion.version, "metrics": old.metrics},
            "decision": decision.reasons, "win_share": decision.win_share,
            "evaluation_rows": outcome.evaluation_rows}, decision.promote)
    return 0


def _evaluate(client, catalog: Catalog, registry: Registry) -> int:
    print("held-out metrics per version (group cross-validation at training time):")
    rows = {e["version"] + f" [{e['status']}]": e["metrics"] for e in registry.entries()}
    print(_metrics_table(rows) if rows else "  no trained versions yet (version 0 = cold start)")
    print("\nlive precision per version (reviewer decisions on its suggestions; exploration separately; the audit "
          "sample is the unbiased estimate):")
    live = defaultdict(lambda: {"regular": [0, 0], "exploration": [0, 0], "audit sample": [0, 0]})
    for e in client.training_examples():
        version = (e.get("suggestion") or {}).get("modelVersion")
        if version is None:
            continue
        flags = e.get("flags") or []
        kind = "exploration" if any(f.startswith(EXPLORATION_PREFIX) for f in flags) else "regular"
        live[version][kind][0 if e["status"] == "approved" else 1] += 1
        if any(f.startswith(AUDIT_PREFIX) for f in flags):     # also counted above; unbiased estimate of precision
            live[version]["audit sample"][0 if e["status"] == "approved" else 1] += 1
    for version, kinds in sorted(live.items()):
        parts = []
        for kind, (approved, rejected) in kinds.items():
            if approved + rejected:
                parts.append(f"{kind} {approved}/{approved + rejected} approved "
                             f"(precision {approved / (approved + rejected):.3f})")
        print(f"  {version}: " + "; ".join(parts))
    na = [d for d in client.training_not_applicable() if not d["withdrawn"]]
    flagged = sum(1 for d in na if check_scope(d["requirement"]["verbatimText"], d["requirement"]["section"],
                                               d["product"]["code"], d["product"]["lineOfBusiness"] or "").flags)
    print(f"\nscope flags: {flagged} of {len(na)} confirmed not-applicable decisions would have been flagged "
          f"(possible_exclusion / possible_scope)")
    return 0


def _metrics_table(rows: dict[str, dict]) -> str:
    keys = ["n", "positives", "threshold", "precision", "recall", "f1", "average_precision", "brier", "ece"]
    lines = [f"  {'':<34}" + "".join(f"{k[:9]:>10}" for k in keys)]
    for name, m in rows.items():
        lines.append(f"  {name:<34}" + "".join(f"{'-' if m.get(k) is None else m[k]:>10}" for k in keys))
    return "\n".join(lines)


def _gold(args, settings: Settings) -> int:
    """evaluate --gold: models trained in a temporary folder (never the model directory), scored on held-out families."""
    world = json.loads(Path(args.world).read_text(encoding="utf-8"))
    if world.get("synthetic") is not True:
        print("refused: the gold evaluation only runs on a SYNTHETIC learning-demo world", file=sys.stderr)
        return 3
    if not 0 < args.band < 1:
        print("--band must be between 0 and 1", file=sys.stderr)
        return 2
    print(simulation.BANNER)
    params = _simulation_params(settings, "uncertainty", "fixed+conflict", rounds=args.rounds, budget=args.budget)
    with tempfile.TemporaryDirectory() as tmp:
        report = gold.evaluate(world, _embedder(settings), params, Path(tmp) / "models", args.band)
    for r in report.rounds:
        print(f"round {r.round}: {r.decisions:>3} decisions, champion {r.champion:<24} {r.event}")
    print()
    print("\n".join(gold.lines(report)))
    return 0


def _simulation_params(settings: Settings, strategy: str, design: str, **overrides) -> "simulation.Params":
    return simulation.Params(strategy=strategy, design=design, seed=settings.seed, top_k=settings.suggest_top_k,
                             retrieve_k=settings.retrieve_k, exploration_share=settings.exploration_share,
                             exploration_max=settings.exploration_max, target_precision=settings.target_precision,
                             min_labels=settings.min_labels, min_per_class=settings.min_per_class,
                             min_gain=settings.promotion_min_gain, cold_threshold=settings.cold_start_threshold,
                             **overrides)


def _simulate(args, settings: Settings) -> int:
    world = json.loads(Path(args.world).read_text(encoding="utf-8"))
    if world.get("synthetic") is not True:
        print("refused: the simulation only runs on the SYNTHETIC learning-demo world", file=sys.stderr)
        return 3
    embedder = _embedder(settings)
    print(simulation.BANNER)
    results = []
    for strategy in (STRATEGIES if args.strategy == "all" else (args.strategy,)):
        params = _simulation_params(settings, strategy, args.design, rounds=args.rounds, budget=args.budget,
                                    noise=args.noise, held_out=args.held_out)
        for r in simulation.run(world, embedder, params):
            results.append(r)
            print(f"{r.strategy:<11} round {r.round}: {r.decisions:>3} decisions, champion {r.champion:<22} "
                  f"{r.event:<34} held-out: {r.suggested:>3} suggested, precision {_f(r.precision)}, "
                  f"recall {_f(r.recall)}, AP {_f(r.average_precision)}, Brier {_f(r.brier)}, "
                  f"conflicts flagged {r.conflicts_flagged}")
    report = simulation.write_reports(results, Path(args.out), params, args.world, embedder.name)
    print(f"report: {report} (+ simulation.csv)")
    return 0


def _f(v) -> str:
    return "-" if v is None else f"{v:.3f}"


def _models(registry: Registry) -> int:
    entries = registry.entries()
    if not entries:
        print("no trained versions; version 0 (cold start) is in use")
    for e in entries:
        m = e["metrics"]
        print(f"{e['version']:<28} {e['status']:<9} trained {e['trained_at']} on {e['labels']['total']} decisions "
              f"({e['data_kind']}); AP {m['average_precision']}, Brier {m['brier']}, threshold {m['threshold']}")
    return 0


# ---------------- explain ----------------

def _explain(catalog: Catalog, builder: FeatureBuilder, model, requirement_id: str, artifact_id: str) -> int:
    requirement = next((r for r in catalog.requirements if r.id == requirement_id), None)
    artifact = next((a for a in catalog.artifacts if a.id == artifact_id), None)
    if requirement is None or artifact is None:
        print("unknown id, superseded requirement or expired/older artifact version", file=sys.stderr)
        return 1
    product = next(p for p in catalog.products if p.id == artifact.product_id)
    c = builder.pair(requirement, product, artifact)
    x = builder.vector(c)
    p = model.probability(x)
    print(f"{requirement.section} x {product.code} {artifact.code} v{artifact.version}"
          f"{' (existing: ' + c.existing + ')' if c.existing else ''}")
    print(f"model {model.version}: probability {p:.3f} (threshold {model.threshold})")
    for name, value in sorted(model.contributions(x).items(), key=lambda kv: -abs(kv[1])):
        if c.features[name] or value:
            print(f"  {name:<22} value {c.features[name]:>8.3f}  contribution {value:+.3f}")
    print("flags:", list(_flags(c)) or "none")
    print("rationale:", build_rationale(c, model.contributions(x), p, model.version, "threshold"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
