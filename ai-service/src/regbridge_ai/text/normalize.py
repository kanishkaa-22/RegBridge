"""Text preparation: remove synthetic-data boilerplate, split into sentences, and turn text into stemmed words.

Verbatim requirement text is never changed in RegBridge; these functions only build the matcher's view of it.
"""
import re
from functools import lru_cache

from py_rust_stemmers import SnowballStemmer

# Markers that say a text is synthetic. They carry no meaning for matching, and every artifact or requirement of
# the seed has one, so they'd make everything look similar.
BOILERPLATE = [
    re.compile(r"\[(?:FICTITIOUS|SYNTHETIC)[A-Z ]*\]\s*"),                  # [FICTITIOUS TEXT FOR TESTING]
    re.compile(r"\bSYNTHETIC SAMPLE FORM - NOT A REAL INSURANCE FORM\.\s*"),
    re.compile(r"\bSYNTHETIC RATE TABLE - ILLUSTRATIVE ONLY\.\s*"),
    re.compile(r"\bSYNTHETIC INTERNAL GUIDELINE\.\s*"),
]

# Abbreviations whose full stop doesn't end a sentence.
_ABBREVIATIONS = re.compile(r"\b(Rs|No|Nos|e\.g|i\.e|viz|etc|Reg|Regs|Para|Sec|vs)\.", re.IGNORECASE)
_PROTECTED_DOT = "<dot>"
# A sentence ends at . ; or ! followed by whitespace and an upper-case letter, a digit, a quote or a bracket.
_SENTENCE_END = re.compile(r"(?<=[.;!])\s+(?=[A-Z0-9(\"'₹])")
_WORD = re.compile(r"[a-z0-9]+")

STOPWORDS = frozenset("""
a an and any are as at be been by for from has have if in into is it its of on or such than that the their them
then there these this those to was were which who whom will with shall may must every all each other per
""".split())

_STEMMER = SnowballStemmer("english")


def strip_boilerplate(text: str) -> str:
    for pattern in BOILERPLATE:
        text = pattern.sub("", text)
    return text.strip()


def sentences(text: str) -> list[str]:
    """Sentences (and ;-separated clauses) of a text, without empty pieces."""
    protected = _ABBREVIATIONS.sub(lambda m: m.group(1) + _PROTECTED_DOT, text)
    parts = _SENTENCE_END.split(protected)
    return [p.replace(_PROTECTED_DOT, ".").strip() for p in parts if p.strip()]


def words(text: str) -> list[str]:
    """Lower-case words and numbers, in order (stop words kept: anchors and bounds need them)."""
    return _WORD.findall(text.lower())


@lru_cache(maxsize=50_000)
def stem(word: str) -> str:
    return _STEMMER.stem_word(word)


def terms(text: str) -> list[str]:
    """Stemmed content words, for keyword matching (stop words removed)."""
    return [stem(w) for w in words(text) if w not in STOPWORDS and len(w) > 1]
