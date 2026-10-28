"""Explainable features for one requirement x artifact pair (feature schema f1), computed for every candidate of a
requirement x product cell. Every value is deterministic and rounded to 6 decimals."""
from dataclasses import dataclass

import numpy as np

from regbridge_ai.catalog import Artifact, Catalog, Product, Requirement
from regbridge_ai.flags import QuantityCheck, ScopeCheck, check_quantities, check_scope
from regbridge_ai.retrieve.bm25 import BM25
from regbridge_ai.retrieve.embedder import Embedder
from regbridge_ai.text.glossary import coverage, glossary_terms
from regbridge_ai.text.normalize import STOPWORDS, sentences, stem, strip_boilerplate, terms, words
from regbridge_ai.text.quantities import Quantity, quantities

FEATURE_SCHEMA = "f1"
KINDS = ["form_wording", "form_schedule", "form_cis", "form_endorsement", "form_other", "rule", "rate", "guideline"]
FEATURES = ["emb_max", "emb_cover", "bm25", "glossary", *("type_" + k for k in KINDS),
            "line_fit", "exclusion", "qty_agree", "qty_conflict"]


@dataclass
class Candidate:
    requirement: Requirement
    product: Product
    artifact: Artifact
    features: dict[str, float]
    best_pair: tuple[str, str, float]     # requirement sentence, artifact sentence, similarity
    shared_terms: list[str]               # rarest shared words (BM25)
    shared_glossary: list[str]
    quantities: QuantityCheck
    scope: ScopeCheck
    existing: str | None                  # status of an existing mapping of this pair, if any


def artifact_text(a: Artifact) -> str:
    """What the matcher reads of an artifact: title, body (boilerplate removed) and, for rate tables, the unit."""
    parts = [a.title.strip().rstrip(".") + ".", strip_boilerplate(a.body)]
    unit = a.attributes.get("unit") if a.type == "rate" else None
    if unit:
        parts.append(f"Unit: {unit}.")
    return " ".join(p for p in parts if p)


class FeatureBuilder:
    """Scores requirement x artifact pairs. The catalog gives the suggestable artifacts (each product's cell); for
    training, extra requirement wordings and artifact versions (the exact texts a decision was made on) can be added:
    they are indexed too, and a pair is always scored against its product's cell plus itself."""

    def __init__(self, catalog: Catalog, embedder: Embedder, extra_requirements: list[Requirement] = (),
                 extra_artifacts: list[Artifact] = ()):
        self.catalog = catalog
        requirements = list({r.id: r for r in [*catalog.requirements, *extra_requirements]}.values())
        artifacts = list({a.id: a for a in [*catalog.artifacts, *extra_artifacts]}.values())
        self._art_text = {a.id: artifact_text(a) for a in artifacts}
        self._art_sentences = {k: sentences(t) for k, t in self._art_text.items()}
        # the verbatim text alone (its sentences, its figures) and with its context (a list item's lead-in and
        # headings: "Minimum Information to be given to customers at the time of sale: extent of insurance cover.")
        self._req_text = {r.id: strip_boilerplate(r.text) for r in requirements}
        self._req_context = {r.id: strip_boilerplate(r.context) for r in requirements}
        self._req_match = {k: f"{self._req_context[k]} {t}".strip() for k, t in self._req_text.items()}
        self._req_sentences = {k: sentences(t) for k, t in self._req_text.items()}
        # each requirement sentence is embedded with its context before it; the rationale still quotes the sentence
        self._req_embedded = {k: [f"{self._req_context[k]} {s}".strip() for s in ss]
                              for k, ss in self._req_sentences.items()}
        everything = sorted({s for ss in self._art_sentences.values() for s in ss}
                            | {s for ss in self._req_embedded.values() for s in ss})
        vectors = embedder.embed(everything)
        self._vector = {s: vectors[i] for i, s in enumerate(everything)}
        self._art_index = {a.id: i for i, a in enumerate(artifacts)}
        self._bm25 = BM25([terms(self._art_text[a.id]) for a in artifacts])
        self._req_terms = {k: terms(t) for k, t in self._req_match.items()}
        # stem -> the word as first written in the requirement (the rationale shows words, not stems)
        self._surface = {k: _surface_forms(t) for k, t in self._req_match.items()}
        self._glossary = {**{k: glossary_terms(t) for k, t in self._art_text.items()},
                          **{k: glossary_terms(t) for k, t in self._req_match.items()}}
        # figures only from the verbatim text: a number in a heading or lead-in is not the requirement's
        self._qty: dict[str, list[Quantity]] = {**{k: quantities(t) for k, t in self._art_text.items()},
                                                **{k: quantities(t) for k, t in self._req_text.items()}}

    def candidates(self, requirement: Requirement, product: Product, retrieve_k: int) -> list[Candidate]:
        """Every artifact of the product scored against the requirement, keeping the top retrieve_k by meaning and
        the top retrieve_k by keywords (high recall); bm25 is normalised within this cell."""
        arts = self._cell(requirement, product)
        if not arts:
            return []
        query = self._req_terms[requirement.id]
        raw_bm25 = {a.id: self._bm25.score(query, self._art_index[a.id]) for a in arts}
        sims = {a.id: self._similarity(requirement.id, a.id) for a in arts}
        by_meaning = sorted(arts, key=lambda a: (-sims[a.id][1], a.code, a.version))[:retrieve_k]
        by_words = sorted(arts, key=lambda a: (-raw_bm25[a.id], a.code, a.version))[:retrieve_k]
        kept = {a.id: a for a in by_meaning + by_words}
        top_bm25 = max(raw_bm25.values()) or 1.0
        return [self._candidate(requirement, product, a, raw_bm25[a.id] / top_bm25, sims[a.id])
                for a in sorted(kept.values(), key=lambda a: (a.code, a.version))]

    def pair(self, requirement: Requirement, product: Product, artifact: Artifact) -> Candidate:
        """One pair, e.g. a decided mapping on an old wording or version; bm25 normalised over the cell + itself."""
        query = self._req_terms[requirement.id]
        cell = {a.id: a for a in [*self._cell(requirement, product), artifact]}
        top_bm25 = max(self._bm25.score(query, self._art_index[a]) for a in cell) or 1.0
        raw = self._bm25.score(query, self._art_index[artifact.id])
        return self._candidate(requirement, product, artifact, raw / top_bm25,
                               self._similarity(requirement.id, artifact.id))

    def _cell(self, requirement: Requirement, product: Product) -> list[Artifact]:
        return [a for a in self.catalog.artifacts_of(product.id) if a.synthetic == requirement.synthetic]

    def _candidate(self, requirement: Requirement, product: Product, a: Artifact, bm25: float,
                   sim: tuple[float, float, tuple[str, str, float]]) -> Candidate:
        emb_max, emb_cover, best = sim
        scope = check_scope(self._req_match[requirement.id], requirement.section, product.code,
                            product.line_of_business)
        qty = check_quantities(self._qty[requirement.id], self._qty[a.id])
        kind = a.kind if a.kind in KINDS else "form_other"
        features = {
            "emb_max": emb_max, "emb_cover": emb_cover, "bm25": bm25,
            "glossary": coverage(self._glossary[requirement.id], self._glossary[a.id]),
            **{"type_" + k: float(k == kind) for k in KINDS},
            "line_fit": float(scope.fit), "exclusion": float(scope.excluded),
            "qty_agree": float(len(qty.agree)), "qty_conflict": float(qty.conflicting),
        }
        return Candidate(requirement, product, a, {k: round(v, 6) for k, v in features.items()}, best,
                         [self._surface[requirement.id].get(t, t)
                          for t in self._bm25.shared_terms(self._req_terms[requirement.id], self._art_index[a.id])],
                         sorted(self._glossary[requirement.id] & self._glossary[a.id]), qty, scope,
                         self.catalog.existing.get((requirement.id, a.id)))

    def _similarity(self, req_id: str, art_id: str) -> tuple[float, float, tuple[str, str, float]]:
        """(best sentence similarity, mean over requirement sentences of their best match, the best pair)."""
        rs, arts = self._req_sentences[req_id], self._art_sentences[art_id]
        if not rs or not arts:
            return 0.0, 0.0, ("", "", 0.0)
        req_vectors = np.vstack([self._vector[s] for s in self._req_embedded[req_id]])
        m = req_vectors @ np.vstack([self._vector[s] for s in arts]).T
        i, j = np.unravel_index(int(np.argmax(m)), m.shape)
        best = float(m[i, j])
        return best, float(m.max(axis=1).mean()), (rs[i], arts[j], round(best, 6))

    def vector(self, c: Candidate) -> np.ndarray:
        return np.array([c.features[f] for f in FEATURES])


def _surface_forms(text: str) -> dict[str, str]:
    forms: dict[str, str] = {}
    for w in words(text):
        if w not in STOPWORDS:
            forms.setdefault(stem(w), w)
    return forms
