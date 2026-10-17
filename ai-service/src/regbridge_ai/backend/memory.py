"""An in-memory backend with the same methods as BackendClient, for the offline simulation (and tests). It serves a
learning-demo world and keeps mappings and not-applicable decisions in memory; it applies the intake's main skip rules
(pair exists, confirmed not applicable). Nothing here touches the real backend or a database."""
import itertools


class MemoryBackend:
    def __init__(self, world: dict, hidden_families: set[str] = frozenset()):
        self.world = world
        self.hidden = set(hidden_families)
        self._requirements = {r["id"]: r for r in world["requirements"]}
        self._artifacts = {a["id"]: a for a in world["artifacts"]}
        self._products = {p["id"]: p for p in world["products"]}
        self._mappings: dict[str, dict] = {}                  # id -> mapping
        self._pairs: dict[tuple[str, str], str] = {}         # (requirement, artifact) -> mapping id
        self.not_applicable: set[tuple[str, str]] = set()    # confirmed (requirement, product)
        self._ids = itertools.count(1)
        self.runs: list[dict] = []

    # ---------------- reads (BackendClient interface) ----------------

    def products(self) -> list[dict]:
        return list(self.world["products"])

    def requirements(self, current: bool = True) -> list[dict]:
        return [r for r in self.world["requirements"]
                if r["familyId"] not in self.hidden and (r["current"] or not current)]

    def artifacts(self) -> list[dict]:
        return list(self.world["artifacts"])

    def mappings(self) -> list[dict]:
        return [{"id": m["id"], "status": m["status"], "requirement": {"id": m["requirementId"]},
                 "artifact": {"id": m["artifactId"]}, "confidence": m["confidence"], "flags": m["flags"]}
                for m in self._mappings.values()]

    def confirmed_not_applicable(self) -> list[dict]:
        return [{"requirement": {"id": r}, "product": {"id": p}} for r, p in sorted(self.not_applicable)]

    def training_examples(self) -> list[dict]:
        decided = [m for m in self._mappings.values() if m["status"] != "pending"]
        return [self._example(m) for m in sorted(decided, key=lambda m: (m["decidedAt"], m["id"]))]

    def training_not_applicable(self) -> list[dict]:
        out = []
        for r, p in sorted(self.not_applicable):
            req, prod = self._requirements[r], self._products[p]
            out.append({"decisionId": f"na-{r[:8]}-{p[:8]}", "decidedAt": None, "reason": "out of scope",
                        "withdrawn": False,
                        "requirement": {"id": r, "familyId": req["familyId"], "section": req["section"],
                                        "verbatimText": req["verbatimText"]},
                        "product": {"id": p, "code": prod["code"], "lineOfBusiness": prod["lineOfBusiness"]},
                        "synthetic": True})
        return out

    # ---------------- writes ----------------

    def submit_run(self, body: dict) -> tuple[int, dict]:
        items, created = [], 0
        version = body["model"]["version"]
        for i, s in enumerate(body["suggestions"]):
            pair = (s["requirementId"], s["artifactId"])
            product = self._artifacts[s["artifactId"]]["productId"]
            if pair in self._pairs:
                items.append({"index": i, "result": "skipped", "reason": "pair_exists"})
                continue
            if (s["requirementId"], product) in self.not_applicable:
                items.append({"index": i, "result": "skipped", "reason": "not_applicable"})
                continue
            mid = f"map-{next(self._ids):06d}"
            self._mappings[mid] = {"id": mid, "requirementId": s["requirementId"], "artifactId": s["artifactId"],
                                  "status": "pending", "confidence": s["confidence"], "flags": s.get("flags") or [],
                                  "modelVersion": version, "decidedAt": None}
            self._pairs[pair] = mid
            items.append({"index": i, "result": "created", "mappingId": mid})
            created += 1
        run = {"id": f"run-{len(self.runs) + 1}", "counts": {"submitted": len(items), "created": created,
                                                            "skipped": len(items) - created},
               "skippedByReason": {}}
        self.runs.append(run)
        return 201, {"run": run, "items": items, "replayed": False}

    def decide(self, mapping_id: str, status: str, decided_at: str) -> None:
        m = self._mappings[mapping_id]
        assert m["status"] == "pending", "decisions are final"
        m["status"], m["decidedAt"] = status, decided_at

    def record_not_applicable(self, requirement_id: str, product_id: str) -> None:
        self.not_applicable.add((requirement_id, product_id))

    def pending(self) -> list[dict]:
        return [m for m in self._mappings.values() if m["status"] == "pending"]

    def product_of(self, artifact_id: str) -> str:
        return self._artifacts[artifact_id]["productId"]

    # ---------------- helpers ----------------

    def _example(self, m: dict) -> dict:
        r, a = self._requirements[m["requirementId"]], self._artifacts[m["artifactId"]]
        p = self._products[a["productId"]]
        return {"mappingId": m["id"], "status": m["status"], "decidedAt": m["decidedAt"], "origin": "ai_suggested",
                "confidence": m["confidence"], "comment": None, "flags": m["flags"], "carriedForwardFrom": None,
                "suggestion": {"runId": None, "model": "regbridge-ranker", "modelVersion": m["modelVersion"]},
                "requirement": {"id": r["id"], "familyId": r["familyId"], "regulationId": r["regulationId"],
                                "citation": r["regulationCitation"], "section": r["section"],
                                "verbatimText": r["verbatimText"], "current": r["current"]},
                "artifact": {"id": a["id"], "productId": a["productId"], "productCode": a["productCode"],
                             "lineOfBusiness": p["lineOfBusiness"], "type": a["type"], "code": a["code"],
                             "version": a["version"], "title": a["title"], "body": a["body"],
                             "attributes": a["attributes"], "effectiveDate": a["effectiveDate"],
                             "expirationDate": a["expirationDate"]},
                "synthetic": True}
