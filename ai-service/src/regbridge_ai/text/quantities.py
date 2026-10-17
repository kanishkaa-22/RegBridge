"""Quantities in requirement and artifact text: durations, percentages and rupee amounts, each with its anchor (the
duty it belongs to, e.g. "resolve") and its bound (a deadline "within ..." is a maximum).

Examples: "resolve every grievance within fourteen days" -> 14 days, anchor resolve, bound max;
"interest at bank rate plus 2%" -> 2 percent, anchor interest; "cover of Rs. 15 lakh" -> 1,500,000 INR.
"""
import re
from dataclasses import dataclass

from regbridge_ai.text.normalize import sentences, stem, words

_ONES = ["zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
         "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"]
_TENS = ["twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"]
NUMBER_WORDS = {w: i for i, w in enumerate(_ONES)} | {w: 20 + 10 * i for i, w in enumerate(_TENS)}

_WORD_NUMBER = (r"(?:(?:" + "|".join(_TENS) + r")(?:[- ](?:" + "|".join(_ONES[1:10]) + r"))?"
                r"|" + "|".join(sorted(_ONES, key=len, reverse=True)) + r")")
_DIGITS = r"\d{1,3}(?:,\d{2,3})+(?:\.\d+)?|\d+(?:\.\d+)?"          # 15, 2.5, 2,000, 1,00,000 (Indian grouping)
_NUMBER = r"(?:" + _DIGITS + r"|\b" + _WORD_NUMBER + r"\b)"

DURATION = re.compile(r"(?P<num>" + _NUMBER + r")\s+(?P<working>(?:working|business)\s+)?"
                      r"(?P<unit>hours?|days?|weeks?|months?|years?)\b", re.IGNORECASE)
PERCENT = re.compile(r"(?P<num>" + _NUMBER + r")\s*(?:%|per\s?cent\b|percent\b)", re.IGNORECASE)
AMOUNT = re.compile(r"(?:₹|\bRs\.?|\bINR)\s*(?P<num>" + _DIGITS + r")(?:\s*(?P<scale>lakh|crore)s?\b)?"
                    r"|(?P<num2>" + _DIGITS + r")\s*(?P<scale2>lakh|crore)s?\b", re.IGNORECASE)

_SCALE = {"lakh": 100_000, "crore": 10_000_000}
_HOURS = {"hour": 1, "day": 24, "week": 168}

# The duty a quantity belongs to: words (stemmed) that name it, grouped. The nearest one before the number wins.
ANCHOR_GROUPS = {
    "acknowledge": ["acknowledge", "acknowledgement"],
    "resolve": ["resolve", "resolution", "dispose"],
    "appoint": ["appoint", "appointment"],
    "submit": ["submit", "report", "furnish"],
    "settle": ["settle", "settlement", "reject", "decide"],
    "refund": ["refund", "return"],
    "interest": ["interest"],
    "issue": ["issue"],
    "renew": ["renew", "renewal", "notice"],
    "free_look": ["look"],
    "discount": ["discount"],
    "premium": ["premium"],
    "cover": ["cover", "sum", "limit", "indemnity"],
}
_ANCHOR_BY_STEM = {stem(w): group for group, ws in ANCHOR_GROUPS.items() for w in ws}
_ANCHOR_WINDOW = 12


@dataclass(frozen=True)
class Quantity:
    kind: str          # duration / percent / amount
    value: float       # as written (days for "14 days"; rupees for amounts)
    unit: str          # hour, day, week, month, year, working day, percent, INR
    anchor: str | None
    bound: str | None  # max ("within", "not later than", "up to"), min ("at least", "not less than") or None
    text: str          # as written

    @property
    def display(self) -> str:
        if self.kind == "percent":
            return f"{_fmt(self.value)}%"
        if self.kind == "amount":
            return "₹" + _fmt_inr(self.value)
        return f"{_fmt(self.value)} {self.unit}{'' if self.value == 1 else 's'}"

    @property
    def hours(self) -> float | None:
        """The duration in hours, if it converts exactly (hours, days, weeks); None otherwise."""
        return self.value * _HOURS[self.unit] if self.kind == "duration" and self.unit in _HOURS else None


def parse_number(text: str) -> float:
    t = text.lower().strip()
    if t[0].isdigit():
        return float(t.replace(",", ""))
    parts = re.split(r"[- ]", t)
    return float(sum(NUMBER_WORDS[p] for p in parts))


def quantities(text: str) -> list[Quantity]:
    """Every duration, percentage and amount in the text, sentence by sentence (anchors stay within a sentence)."""
    found = []
    for sentence in sentences(text):
        taken: list[tuple[int, int]] = []
        for m in AMOUNT.finditer(sentence):
            num, scale = (m.group("num"), m.group("scale")) if m.group("num") else (m.group("num2"), m.group("scale2"))
            value = parse_number(num) * (_SCALE[scale.lower()] if scale else 1)
            found.append(_quantity("amount", value, "INR", sentence, m))
            taken.append(m.span())
        for m in PERCENT.finditer(sentence):
            if not _overlaps(m.span(), taken):
                found.append(_quantity("percent", parse_number(m.group("num")), "percent", sentence, m))
                taken.append(m.span())
        for m in DURATION.finditer(sentence):
            if not _overlaps(m.span(), taken):
                unit = m.group("unit").lower().rstrip("s")
                if m.group("working"):
                    unit = "working " + unit
                found.append(_quantity("duration", parse_number(m.group("num")), unit, sentence, m))
    return found


def _quantity(kind: str, value: float, unit: str, sentence: str, m: re.Match) -> Quantity:
    before = words(sentence[:m.start()])
    return Quantity(kind, value, unit, _anchor(before), _bound(before), m.group(0))


def _anchor(before: list[str]) -> str | None:
    for w in reversed(before[-_ANCHOR_WINDOW:]):
        group = _ANCHOR_BY_STEM.get(stem(w))
        if group:
            return group
    return None


def _bound(before: list[str]) -> str | None:
    last = before[-4:]
    stems = {stem(w) for w in last}
    joined = " ".join(last)
    if stems & {"within", "exceed", "maximum", "max"} or any(p in joined for p in ("later than", "more than", "up to")):
        return "max"
    if stems & {"least", "minimum", "min"} or "less than" in joined:
        return "min"
    return None


def _overlaps(span: tuple[int, int], taken: list[tuple[int, int]]) -> bool:
    return any(span[0] < end and start < span[1] for start, end in taken)


def _fmt(value: float) -> str:
    return str(int(value)) if value == int(value) else f"{value:g}"


def _fmt_inr(value: float) -> str:
    if value >= 10_000_000 and value % 100_000 == 0:
        return f"{_fmt(value / 10_000_000)} crore"
    if value >= 100_000 and value % 1_000 == 0:
        return f"{_fmt(value / 100_000)} lakh"
    return f"{int(value):,}" if value == int(value) else f"{value:,.2f}"
