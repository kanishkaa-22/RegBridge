"""Rule-based checks that warn the reviewer: conflicting figures (days, hours, %, rupees) and requirements that
exclude, or only cover, another line of business. Flags never decide anything; a reviewer does.

Direction matters: for a deadline ("within 14 days") an artifact allowing longer is a conflict, one that is stricter
complies (that goes into the rationale, not a flag). When the direction is unclear, the difference is flagged.
"""
import re
from dataclasses import dataclass, field

from regbridge_ai.text.quantities import Quantity

MAX_FLAG_LENGTH = 200

# A requirement that leaves out some policies: "other than a motor insurance policy", "except health insurance
# policies", "excluding marine policies", "does not apply to travel insurance policies".
EXCLUSION = re.compile(
    r"\b(?:other than|except(?:ing)?(?: for)?|excluding|(?:does|shall) not apply to)\s+(?:an?\s+|the\s+)?"
    r"(?P<term>[a-z'][a-z' -]{1,40}?)\s+(?:insurance\s+)?polic(?:y|ies)\b", re.IGNORECASE)
# A requirement written for one line only: "every insurer issuing a motor insurance policy", "in respect of
# health insurance policies", "Benefit Illustration for Life insurance products", "carrying on life insurance
# business" (the circular's wording, often in a heading: the scope check reads the requirement's context too).
SCOPE = re.compile(
    r"\b(?:issuing|issues|issue of|in respect of|applicable to|carrying on|for)\s+"
    r"(?:an?\s+|the\s+|every\s+|all\s+)?"
    r"(?P<term>[a-z'][a-z' -]{1,40}?)\s+insurance\s+(?:polic(?:y|ies)|products?|business)\b", re.IGNORECASE)

# Lines of business: the words that name each line, and the product line_of_business prefixes that belong to it.
LINES = {
    "motor": (("motor", "vehicle"), ("motor",)),
    "health": (("health", "mediclaim"), ("health",)),
    "liability": (("liability",), ("liability",)),
    "employees_compensation": (("employees' compensation", "employees compensation", "workmen"),
                               ("employees_compensation",)),
    "fire": (("fire", "property"), ("fire", "property")),
    "marine": (("marine", "cargo"), ("marine",)),
    "travel": (("travel",), ("travel",)),
    "engineering": (("engineering",), ("engineering",)),
    # life insurers' duties appear in IRDAI's general circulars too ("Benefit Illustration for Life insurance products")
    "life": (("life",), ("life",)),
}


@dataclass
class QuantityCheck:
    agree: list[tuple[Quantity, Quantity]] = field(default_factory=list)
    conflicts: list[str] = field(default_factory=list)   # flags
    stricter: list[str] = field(default_factory=list)    # rationale notes

    @property
    def conflicting(self) -> int:
        return len(self.conflicts)


def check_quantities(requirement: list[Quantity], artifact: list[Quantity]) -> QuantityCheck:
    """Compares each requirement figure with the artifact's figures for the same duty (anchor) and kind."""
    result = QuantityCheck()
    for r in requirement:
        if r.anchor is None:
            continue   # no duty to match on: comparing unrelated numbers would only produce noise
        same_duty = [a for a in artifact if a.kind == r.kind and a.anchor == r.anchor]
        if not same_duty:
            continue
        if any(_equal(r, a) for a in same_duty):
            result.agree.append((r, next(a for a in same_duty if _equal(r, a))))
            continue
        a = same_duty[0]
        if r.kind == "duration" and _unit_family(r) != _unit_family(a):
            result.conflicts.append(_flag(f"unit_mismatch: {a.display} vs {r.display} ({r.anchor})"))
            continue
        laxer = _laxer(r, a)
        if laxer is False:
            result.stricter.append(f"stricter than required: {a.display} vs {r.display} ({r.anchor})")
        else:
            kind = {"duration": "number_mismatch", "percent": "percentage_mismatch", "amount": "amount_mismatch"}[r.kind]
            result.conflicts.append(_flag(f"{kind}: {a.display} vs {r.display}"))
    result.conflicts = list(dict.fromkeys(result.conflicts))
    return result


def line_of(product_line: str) -> str | None:
    for line, (_, prefixes) in LINES.items():
        if any(product_line.startswith(p) for p in prefixes):
            return line
    return None


def _line_named(term: str) -> str | None:
    t = term.lower()
    for line, (names, _) in LINES.items():
        if any(re.search(r"\b" + re.escape(n) + r"\b", t) for n in names):
            return line
    return None


@dataclass(frozen=True)
class ScopeCheck:
    fit: int                 # +1 the requirement is written for this product's line, -1 it excludes it or is
                             # written for another line, 0 nothing said
    excluded: bool
    flags: tuple[str, ...]


def check_scope(requirement_text: str, section: str, product_code: str, product_line: str) -> ScopeCheck:
    line = line_of(product_line)
    for m in EXCLUSION.finditer(requirement_text):
        excluded = _line_named(m.group("term"))
        if excluded and excluded == line:
            return ScopeCheck(-1, True, (_flag(f"possible_exclusion: {section} excludes {m.group('term').strip()} "
                                               f"insurance policies; {product_code} is {product_line}"),))
    for m in SCOPE.finditer(requirement_text):
        scoped = _line_named(m.group("term"))
        if scoped and line and scoped != line:
            return ScopeCheck(-1, False, (_flag(f"possible_scope: {section} applies to {m.group('term').strip()} "
                                                f"insurance policies; {product_code} is {product_line}"),))
        if scoped and scoped == line:
            return ScopeCheck(1, False, ())
    return ScopeCheck(0, False, ())


def _unit_family(q: Quantity) -> str:
    return "calendar" if q.hours is not None else q.unit


def _equal(r: Quantity, a: Quantity) -> bool:
    if r.kind == "duration" and r.hours is not None and a.hours is not None:
        return abs(r.hours - a.hours) < 1e-9
    return r.unit == a.unit and abs(r.value - a.value) < 1e-9


def _laxer(r: Quantity, a: Quantity) -> bool | None:
    """True if the artifact allows more than required, False if it is stricter, None if unclear."""
    if r.kind == "duration":
        if r.hours is not None and a.hours is not None:
            rv, av = r.hours, a.hours
        elif r.unit == a.unit:
            rv, av = r.value, a.value
        else:
            return None
    else:
        rv, av = r.value, a.value
    if r.bound == "max":
        return av > rv
    if r.bound == "min":
        return av < rv
    return None


def _flag(text: str) -> str:
    return text if len(text) <= MAX_FLAG_LENGTH else text[:MAX_FLAG_LENGTH - 1] + "…"
