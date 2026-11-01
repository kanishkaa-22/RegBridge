"""Cross-check of proposed sections against a second, independent text extraction: poppler's pdftotext, run locally on
the same PDF (no text leaves the machine).

The backend's extraction (PDFBox) feeds the splitter; if it ever joined two words ("fairlyat") or kept a stray
character, the verbatim check could not notice, as it compares with that same extraction. Here every word of every
proposal (its text and its context pieces) must also appear in pdftotext's text of those pages; a word that doesn't is
a warning, and if it is two of pdftotext's consecutive words run together, the warning says so ("fairly at").

Words are compared exactly (case and inner punctuation count); only the punctuation around a word is set aside, and a
word pdftotext breaks at a line end ("com-" / "municated") is accepted joined with or without its hyphen.
"""
from __future__ import annotations

import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path

EDGE_PUNCTUATION = "\"'“”‘’()[]{},.;:!?"
GIT_PDFTOTEXT = Path(r"C:\Program Files\Git\mingw64\bin\pdftotext.exe")   # comes with Git for Windows


@dataclass(frozen=True)
class Warning:
    section: str
    where: str          # "text" or the context piece's label and kind
    word: str
    hint: str           # what pdftotext has instead, if known

    def text(self) -> str:
        found = f" (pdftotext has \"{self.hint}\")" if self.hint else ""
        return f"cross-check: \"{self.word}\" in the {self.where} is not in pdftotext's text{found}: check the page"


def find_pdftotext(explicit: str | None = None) -> str | None:
    """The pdftotext to use: the one given, else the one on PATH, else Git for Windows' copy; None if there is none."""
    if explicit:
        return explicit if Path(explicit).exists() or shutil.which(explicit) else None
    return shutil.which("pdftotext") or (str(GIT_PDFTOTEXT) if GIT_PDFTOTEXT.exists() else None)


def pdftotext(executable: str, pdf: Path, first: int | None, last: int | None) -> str:
    """pdftotext's text of the pages (UTF-8, its default reading order)."""
    args = [executable, "-enc", "UTF-8"]
    args += ["-f", str(first)] if first else []
    args += ["-l", str(last)] if last else []
    result = subprocess.run([*args, str(pdf), "-"], capture_output=True, check=True)
    return result.stdout.decode("utf-8")


def bare(token: str) -> str:
    return token.strip(EDGE_PUNCTUATION)


@dataclass
class Reference:
    words: set[str]
    runs: dict[str, str]        # two consecutive words run together -> the two words

    @classmethod
    def of(cls, text: str) -> "Reference":
        raw = text.split()
        tokens = [t for t in (bare(t) for t in raw) if t]
        words, runs = set(tokens), {}
        for first, second in zip(tokens, tokens[1:]):
            if first.endswith("-"):             # a word broken at a line end: accept it joined either way
                words.add(first + second)
                words.add(first[:-1] + second)
        for first, second in zip(raw, raw[1:]):     # run together as printed: "(with-profits)or"
            runs.setdefault(bare(first + second), f"{first} {second}")
        return cls(words, runs)


def check(proposals: list, reference: Reference) -> list[Warning]:
    """Every word of every proposal's text and context that the reference lacks."""
    warnings = []
    for proposal in proposals:
        parts = [("text", proposal.text)] + [(f"context ({piece['label']} {piece['kind'].replace('_', ' ')})",
                                              piece["text"]) for piece in proposal.context]
        for where, text in parts:
            for token in text.split():
                word = bare(token)
                if word and word not in reference.words:
                    # two words run together, or a hyphen pdftotext dropped at a line end ("nonparticipating")
                    hint = reference.runs.get(word) or (word.replace("-", "") if word.replace("-", "") in
                                                        reference.words else "")
                    warnings.append(Warning(proposal.section, where, word, hint))
    return warnings
