"""What the matcher works on, built from backend (API-shaped) data: current requirements, products, the artifact
version to suggest for each artifact family, existing pairs and not-applicable pairs.

The same shapes come from the HTTP client and from the seed fixture, so there is one parsing path.
"""
import datetime as dt
import json
from dataclasses import dataclass, field

IST = dt.timezone(dt.timedelta(hours=5, minutes=30))   # India has no daylight saving time


def today_in_india() -> dt.date:
    return dt.datetime.now(IST).date()


@dataclass(frozen=True)
class Requirement:
    id: str
    regulation_id: str
    citation: str
    section: str
    text: str
    synthetic: bool
    context: str = ""      # the words printed around the text that it needs (headings, lead-ins), never part of it


def context_of(pieces: list[dict] | None) -> str:
    """A requirement's context pieces (GET /api/requirements' "context") as one text, outermost first."""
    return " ".join(piece["text"] for piece in pieces or [] if piece.get("text"))


@dataclass(frozen=True)
class Product:
    id: str
    code: str
    name: str
    line_of_business: str
    synthetic: bool


@dataclass(frozen=True)
class Artifact:
    id: str
    product_id: str
    product_code: str
    type: str                 # form / rule / rate / guideline
    code: str
    version: int
    title: str
    body: str
    attributes: dict
    effective: dt.date
    expiration: dt.date | None
    synthetic: bool

    @property
    def kind(self) -> str:
        """The artifact type, with the form kind for forms (form_wording, form_cis, ...)."""
        if self.type == "form":
            return "form_" + str(self.attributes.get("form_kind") or "other")
        return self.type


@dataclass
class Catalog:
    requirements: list[Requirement]
    products: list[Product]
    artifacts: list[Artifact]           # per family only the version to suggest (newest non-expired)
    existing: dict[tuple[str, str], str] = field(default_factory=dict)   # (requirement id, artifact id) -> status
    not_applicable: set[tuple[str, str]] = field(default_factory=set)    # (requirement id, product id)
    today: dt.date = field(default_factory=today_in_india)

    @classmethod
    def build(cls, requirements: list[dict], products: list[dict], artifacts: list[dict], mappings: list[dict],
              not_applicable: list[dict], today: dt.date) -> "Catalog":
        reqs = sorted((Requirement(r["id"], r["regulationId"], r["regulationCitation"], r["section"], r["verbatimText"],
                                   r["synthetic"], context_of(r.get("context"))) for r in requirements if r["current"]),
                      key=lambda r: (r.citation, r.section, r.id))
        prods = sorted((Product(p["id"], p["code"], p["name"], p.get("lineOfBusiness") or "", p["synthetic"])
                        for p in products), key=lambda p: p.code)
        return cls(reqs, prods, newest_non_expired([parse_artifact(a) for a in artifacts], today),
                   {(m["requirement"]["id"], m["artifact"]["id"]): m["status"] for m in mappings},
                   {(d["requirement"]["id"], d["product"]["id"]) for d in not_applicable},
                   today)

    def artifacts_of(self, product_id: str) -> list[Artifact]:
        return [a for a in self.artifacts if a.product_id == product_id]


def parse_artifact(a: dict) -> Artifact:
    attributes = a.get("attributes") or {}
    if isinstance(attributes, str):
        attributes = json.loads(attributes)
    return Artifact(a["id"], a["productId"], a["productCode"], a["type"], a["code"], a["version"], a["title"],
                    a.get("body") or "", attributes, dt.date.fromisoformat(a["effectiveDate"]),
                    dt.date.fromisoformat(a["expirationDate"]) if a.get("expirationDate") else None, a["synthetic"])


def newest_non_expired(artifacts: list[Artifact], today: dt.date) -> list[Artifact]:
    """Per family (product, type, code): the highest version that hasn't expired, future versions included (like
    carry forward), so a suggestion doesn't immediately become a change-impact item. Families with every version
    expired are left out (the backend would skip them as artifact_expired)."""
    best: dict[tuple[str, str, str], Artifact] = {}
    for a in artifacts:
        if a.expiration is not None and a.expiration <= today:
            continue
        key = (a.product_id, a.type, a.code)
        if key not in best or a.version > best[key].version:
            best[key] = a
    return sorted(best.values(), key=lambda a: (a.product_code, a.type, a.code, a.version))
