"""regbridge-ai: suggest mappings (dry run or submit), explain one pair, download the embedding model."""
import argparse
import json
import sys

from regbridge_ai.backend.client import BackendClient, BackendError
from regbridge_ai.catalog import Catalog, today_in_india
from regbridge_ai.config import Settings
from regbridge_ai.rank.cold_start import cold_start_model
from regbridge_ai.rank.features import FeatureBuilder
from regbridge_ai.retrieve.embedder import FastEmbedEmbedder
from regbridge_ai.suggest import Suggestion, run_bodies, suggest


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
    sub.add_parser("download-model", help="download the embedding model into the cache (once)")
    args = parser.parse_args(argv)
    settings = Settings()
    try:
        if args.command == "download-model":
            embedder = _embedder(settings)
            embedder.embed(["warm-up"])
            print(f"model {settings.embedding_model} ready in {settings.model_cache_dir}")
            return 0
        with BackendClient(settings.backend_url, settings.service_user_id, settings.http_timeout) as client:
            catalog = load_catalog(client, settings.today or today_in_india())
            embedder = _embedder(settings)
            builder = FeatureBuilder(catalog, embedder)
            model = cold_start_model(embedder.name, settings.cold_start_threshold)
            if args.command == "explain":
                return _explain(catalog, builder, model, args.requirement_id, args.artifact_id)
            suggestions = suggest(catalog, builder, model, settings.suggest_top_k, settings.retrieve_k,
                                  include_existing=args.include_existing, product_code=args.product)
            bodies = run_bodies(suggestions, model)
            if args.json:
                print(json.dumps(bodies, indent=2, ensure_ascii=False))
            else:
                print_table(suggestions, model.version, catalog)
            if args.dry_run or args.include_existing:
                print("\nDry run: nothing submitted.")
                return 0
            if not settings.service_user_id:
                print("REGBRIDGE_AI_SERVICE_USER_ID is not set: cannot submit.", file=sys.stderr)
                return 2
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


def load_catalog(client: BackendClient, today) -> Catalog:
    return Catalog.build(client.requirements(current=True), client.products(), client.artifacts(), client.mappings(),
                         client.confirmed_not_applicable(), today)


def _embedder(settings: Settings) -> FastEmbedEmbedder:
    return FastEmbedEmbedder(settings.embedding_model, str(settings.model_cache_dir), settings.onnx_threads)


def print_table(suggestions: list[Suggestion], version: str, catalog: Catalog) -> None:
    new = [s for s in suggestions if s.reason != "existing"]
    print(f"regbridge-ranker {version} on {catalog.today} (India): {len(new)} new suggestions"
          + (f", {len(suggestions) - len(new)} existing pairs shown" if len(new) < len(suggestions) else ""))
    print(f"{'requirement':<18} {'product':<8} {'artifact':<12} {'conf':>5}  {'reason':<10} flags")
    for s in suggestions:
        c = s.candidate
        reason = s.reason if s.reason != "existing" else f"[{c.existing}]"
        if (c.requirement.id, c.product.id) in catalog.not_applicable:
            reason += " (n/a)"
        print(f"{c.requirement.section:<18} {c.product.code:<8} {c.artifact.code + ' v' + str(c.artifact.version):<12} "
              f"{s.confidence:>5.3f}  {reason:<10} {'; '.join(s.flags)}")


def _explain(catalog: Catalog, builder: FeatureBuilder, model, requirement_id: str, artifact_id: str) -> int:
    requirement = next((r for r in catalog.requirements if r.id == requirement_id), None)
    artifact = next((a for a in catalog.artifacts if a.id == artifact_id), None)
    if requirement is None or artifact is None:
        print("unknown id, superseded requirement or expired/older artifact version", file=sys.stderr)
        return 1
    product = next(p for p in catalog.products if p.id == artifact.product_id)
    c = next((c for c in builder.candidates(requirement, product, len(catalog.artifacts)) if c.artifact.id == artifact_id))
    x = builder.vector(c)
    p = model.probability(x)
    from regbridge_ai.rationale import build_rationale
    from regbridge_ai.suggest import _flags
    print(f"{requirement.section} x {product.code} {artifact.code} v{artifact.version}"
          f"{' (existing: ' + c.existing + ')' if c.existing else ''}")
    print(f"probability {p:.3f} (threshold {model.threshold})")
    for name, value in sorted(model.contributions(x).items(), key=lambda kv: -abs(kv[1])):
        if c.features[name] or value:
            print(f"  {name:<22} value {c.features[name]:>8.3f}  contribution {value:+.3f}")
    print("flags:", list(_flags(c)) or "none")
    print("rationale:", build_rationale(c, model.contributions(x), p, model.version, "threshold"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
