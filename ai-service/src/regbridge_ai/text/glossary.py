"""The insurance glossary (data/glossary.toml): which insurance terms a text mentions."""
import tomllib
from functools import lru_cache
from importlib import resources

from regbridge_ai.text.normalize import stem, words


@lru_cache(maxsize=1)
def _variants() -> dict[str, list[tuple[str, ...]]]:
    """term -> its variants as tuples of stemmed words."""
    data = tomllib.loads(resources.files("regbridge_ai").joinpath("data/glossary.toml").read_text(encoding="utf-8"))
    return {term: [tuple(stem(w) for w in words(v)) for v in variants] for term, variants in data["terms"].items()}


def glossary_terms(text: str) -> set[str]:
    """The glossary terms mentioned in the text (a phrase counts when its words appear consecutively)."""
    stems = [stem(w) for w in words(text)]
    found = set()
    for term, variants in _variants().items():
        for v in variants:
            if v and any(tuple(stems[i:i + len(v)]) == v for i in range(len(stems) - len(v) + 1)):
                found.add(term)
                break
    return found


def coverage(requirement_terms: set[str], artifact_terms: set[str]) -> float:
    """Share of the requirement's glossary terms that the artifact mentions too (0 when the requirement has none)."""
    return len(requirement_terms & artifact_terms) / len(requirement_terms) if requirement_terms else 0.0
