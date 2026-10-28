"""Proposed sections of a regulation document, from its extracted page text (GET /api/documents/{id}/pages).

Rules, tuned on the IRDAI master circular's English version (the reviewer edits every proposal before it is used):

* Lines repeated at the top or bottom of many pages (running headers, "142 | Page" footers; digits ignored) and lines
  that are mostly Devanagari (the Hindi version of a bilingual document) are dropped.
* A chapter heading ("CHAPTER III" and the title line after it, in whatever case) is context, not a section.
* A numbered paragraph ("8.", "12.3.") is a section, and so is each roman sub-item under it ("8(ii)"): the smallest
  numbered unit that states one duty. Lettered points ("a.", "a)", "(a)"), bullets and notes stay inside their unit.
  "i." right after "h." is a letter, not a roman numeral.
* A number is a new paragraph only in sequence (8 after 7, 12.3 after 12.2); anything else is a wrapped line of text,
  with a note. A paragraph with sub-items whose own text is only a short heading ("13. Declaration") is context.
* A short unnumbered line without closing punctuation just before a numbered paragraph ("Use of Digilocker
  facility") is a side heading: context for that paragraph, never text of the one before. A chapter heading ends the
  paragraph before it; a line outside any paragraph is noted, never attached.
* Proposals stop at a schedule or annexure heading and at a chapter on repeals (a list of repealed circulars).
* Text is the document's lines joined with single spaces; a hyphen at a line end is kept (some words keep theirs, e.g.
  "piece-meal") and noted, so the reviewer can check it against the page.

Section labels: "Para 12.3", "Para 8(ii)", "Para 12.3(i)".

coverage() checks the result against the pages without trusting the splitter's own bookkeeping: what share of the
text lies inside a proposed section, what is a heading kept as context, and every passage that is in neither (so a
dropped sentence shows up).
"""
from __future__ import annotations

import re
from collections import Counter
from dataclasses import dataclass, field

ROMAN = ["i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii", "xiii", "xiv", "xv", "xvi", "xvii",
         "xviii", "xix", "xx"]

DIGITS = re.compile(r"\d+")
WHITESPACE = re.compile(r"\s+")
CHAPTER = re.compile(r"^CHAPTER\s+([IVXL]+)\s*$", re.IGNORECASE)
STOP_HEADING = re.compile(r"^(?:SCHEDULE\s+[A-Z]\b|ANNEXURE\s+\d+|Annexure\s+\d+\s*:)")
REPEAL_TITLE = re.compile(r"^REPEAL\b", re.IGNORECASE)
TOP = re.compile(r"^(\d{1,2})\.\s+(.*)$")
SUB = re.compile(r"^(\d{1,2})\.(\d{1,2})\.?\s+(.*)$")
ROMAN_ITEM = re.compile(r"^\(?(" + "|".join(sorted(ROMAN, key=len, reverse=True)) + r")[.)]\s+(.*)$")
LETTER_ITEM = re.compile(r"^\(?([a-z])[.)]\s+(.*)$")
LINE_END_HYPHEN = re.compile(r"[A-Za-z]-$")

EDGE_LINES = 3
HEADING_ONLY_WORDS = 8


@dataclass
class Proposal:
    section: str
    text: str
    page: int
    context: str = ""
    notes: list[str] = field(default_factory=list)


@dataclass
class _Unit:
    section: str
    page: int
    lines: list[str]
    context: str
    level: int                       # 0 = n., 1 = n.m., 2 = roman under either
    parent: _Unit | None = None
    children: int = 0
    notes: list[str] = field(default_factory=list)


def line_key(line: str) -> str:
    return DIGITS.sub("#", WHITESPACE.sub(" ", line).strip())


def is_devanagari(line: str) -> bool:
    """Mostly Devanagari: more Devanagari letters than Latin ones (the Hindi lines of a bilingual page)."""
    deva = sum(1 for c in line if 0x0900 <= ord(c) <= 0x097F)
    latin = sum(1 for c in line if c.isascii() and c.isalpha())
    return deva > 0 and deva >= latin


def repeated_edge_lines(pages: list[dict]) -> set[str]:
    """Lines at the top or bottom of at least 3 pages and of at least a third of them (as the backend's check does)."""
    count: Counter[str] = Counter()
    with_text = 0
    for page in pages:
        lines = [line_key(line) for line in page["text"].split("\n") if line_key(line)]
        if not lines:
            continue
        with_text += 1
        edges = set(lines[:EDGE_LINES]) | set(lines[-EDGE_LINES:])
        count.update(edges)
    needed = max(3, (with_text + 2) // 3)
    return {key for key, n in count.items() if n >= needed}


def _read_lines(pages: list[dict]) -> list[tuple[int, str, str]]:
    """(page, line, kind) for every non-blank line; kind is "edge" (a repeated header or footer), "devanagari" or
    "text"."""
    repeated = repeated_edge_lines(pages)
    result = []
    for page in pages:
        raw = page["text"].split("\n")
        keyed = [i for i, line in enumerate(raw) if line_key(line)]
        edges = set(keyed[:EDGE_LINES]) | set(keyed[-EDGE_LINES:])
        for i, line in enumerate(raw):
            text = line.strip()
            if not text:
                continue
            if i in edges and line_key(line) in repeated:
                kind = "edge"
            elif is_devanagari(text):
                kind = "devanagari"
            else:
                kind = "text"
            result.append((page["page"], text, kind))
    return result


def _lines(pages: list[dict]) -> list[tuple[int, str]]:
    """(page, line) for every line worth reading: no repeated edges, no Devanagari, no blank lines."""
    return [(page, text) for page, text, kind in _read_lines(pages) if kind == "text"]


def is_side_heading(line: str, next_line: str) -> bool:
    """A short unnumbered line without closing punctuation, just before a numbered paragraph or a chapter: a heading
    such as "Use of Digilocker facility" (context for that paragraph, never part of the text before it)."""
    numbered = TOP.match(next_line) or SUB.match(next_line) or CHAPTER.match(next_line)
    numbered_itself = TOP.match(line) or SUB.match(line) or ROMAN_ITEM.match(line) or LETTER_ITEM.match(line)
    return bool(numbered) and len(line.split()) <= HEADING_ONLY_WORDS and line[:1].isupper() \
        and not line.endswith((".", ";", ":", ",")) and not numbered_itself


def join(lines: list[str]) -> tuple[str, list[str]]:
    """The lines as one text; a line-end hyphen after a letter is kept (no space after it) and noted."""
    text, notes = "", []
    for line in lines:
        if not text:
            text = line
        elif LINE_END_HYPHEN.search(text):
            word = (text.rsplit(" ", 1)[-1] + line.split(" ", 1)[0]).rstrip(".,;:)")
            notes.append(f"line-end hyphen kept in \"{word}\": check against the page")
            text += line
        else:
            text += " " + line
    return WHITESPACE.sub(" ", text).strip(), notes


def split(pages: list[dict]) -> tuple[list[Proposal], list[str]]:
    """Proposed sections and notes about the document as a whole (where proposals stopped, skipped numbers)."""
    units: list[_Unit] = []
    notes: list[str] = []
    chapter = ""
    expect_title = False
    top: _Unit | None = None
    sub: _Unit | None = None
    current: _Unit | None = None
    last_letter = ""
    heading = ""
    lines = _lines(pages)
    for index, (page, line) in enumerate(lines):
        if STOP_HEADING.match(line):
            notes.append(f"stopped at page {page}: \"{line[:60]}\" (schedules and annexures are not proposed)")
            break
        chapter_match = CHAPTER.match(line)
        if chapter_match:
            chapter, expect_title = f"Chapter {chapter_match.group(1).upper()}", True
            current, heading = None, ""          # a chapter ends the paragraph before it
            continue
        if expect_title:
            expect_title = False
            if not (TOP.match(line) or SUB.match(line)):    # the chapter's title, in whatever case
                if REPEAL_TITLE.match(line):
                    notes.append(f"stopped at page {page}: {chapter} \"{line[:60]}\" (repealed circulars, not duties)")
                    break
                chapter = f"{chapter} - {line[:1].upper()}{line[1:].lower()}"
                continue
        if is_side_heading(line, lines[index + 1][1] if index + 1 < len(lines) else ""):
            heading = line                       # context for the paragraph that follows
            continue
        sub_match = SUB.match(line)
        top_match = TOP.match(line)
        roman = ROMAN_ITEM.match(line)
        letter = LETTER_ITEM.match(line)
        if sub_match and top is not None and int(sub_match.group(1)) == _number(top) \
                and int(sub_match.group(2)) == _last_sub(top, sub) + 1:
            sub = _Unit(f"Para {sub_match.group(1)}.{sub_match.group(2)}", page, [sub_match.group(3)],
                        _context(top.context, top), 1)
            top.children += 1
            current, last_letter = sub, ""
            units.append(sub)
        elif top_match and (top is None or int(top_match.group(1)) == _number(top) + 1):
            context = f"{chapter}; {heading}" if chapter and heading else chapter or heading
            top = _Unit(f"Para {top_match.group(1)}", page, [top_match.group(2)], context, 0)
            sub, current, last_letter, heading = None, top, "", ""
            units.append(top)
        elif roman and top is not None and not (roman.group(1) == "i" and last_letter == "h") \
                and _is_next_roman(roman.group(1), current):
            parent = current.parent if current is not None and current.level == 2 else current
            item = _Unit(f"{parent.section}({roman.group(1)})", page, [roman.group(2)],
                         _context(top.context, parent), 2, parent)
            parent.children += 1
            current, last_letter = item, ""
            units.append(item)
        elif current is None:
            notes.append(f"page {page}: \"{line[:40]}\" is outside any numbered paragraph; not proposed")
        else:
            if letter:
                last_letter = letter.group(1)
            elif top_match or sub_match:
                notes.append(f"page {page}: \"{line[:40]}\" is out of sequence; kept as text of {current.section}")
            current.lines.append(line)
    proposals = []
    for unit in units:
        text, unit_notes = join(unit.lines)
        if unit.children and len(text.split()) <= HEADING_ONLY_WORDS:
            continue                  # a heading over its sub-items: context only
        proposals.append(Proposal(unit.section, text, unit.page, unit.context, unit_notes + unit.notes))
    return proposals, notes


def _number(unit: _Unit) -> int:
    return int(unit.section.removeprefix("Para ").split(".")[0].split("(")[0])


def _last_sub(top: _Unit, sub: _Unit | None) -> int:
    if sub is None or not sub.section.startswith(top.section + "."):
        return 0
    return int(sub.section.split(".")[1].split("(")[0])


def _is_next_roman(numeral: str, current: _Unit | None) -> bool:
    """i starts a list; any other numeral must follow the previous one at the same level."""
    if numeral == "i":
        return True
    if current is None or current.level != 2:
        return False
    previous = current.section.rsplit("(", 1)[-1].rstrip(")")
    return previous in ROMAN and ROMAN.index(numeral) == ROMAN.index(previous) + 1


def _context(outer: str, parent: _Unit) -> str:
    """The chapter and side heading (the top paragraph's context), then the parent paragraph's first line."""
    heading, _ = join(parent.lines[:1])
    return f"{outer}; {parent.section}: {heading[:120]}" if outer else f"{parent.section}: {heading[:120]}"


@dataclass
class Leftover:
    page: int
    text: str


@dataclass
class Coverage:
    """How much of the text read ended up in a proposal, in characters without spaces. Repeated headers and footers
    are not counted; Devanagari lines (the Hindi version) are counted apart."""
    total: int
    in_sections: int
    in_context: int
    devanagari: int
    leftovers: list[Leftover]

    @property
    def share(self) -> float:
        return self.in_sections / self.total if self.total else 1.0


def coverage(pages: list[dict], proposals: list[Proposal]) -> Coverage:
    """Checks the proposals against the pages independently of how the splitter built them. Line by line in reading
    order, a line must continue the proposals' text exactly where the previous line ended (a proposal is its lines
    joined); otherwise it is a heading kept as context (a chapter title, a side heading, "13. Declaration") or a
    leftover. Consecutive leftover lines on one page form one passage, so a dropped sentence shows up as itself."""
    stream = "\n".join(proposal.text for proposal in proposals)
    contexts = " | ".join(proposal.context for proposal in proposals).lower()
    cursor = 0
    total = in_sections = in_context = devanagari = 0
    leftovers: list[Leftover] = []
    continues_leftover = False
    for page, text, kind in _read_lines(pages):
        line = WHITESPACE.sub(" ", text)
        size = len(line.replace(" ", ""))
        if kind == "edge":
            continue
        if kind == "devanagari":
            devanagari += size
            continue
        total += size
        start = cursor
        while start < len(stream) and stream[start] in (" ", "\n"):
            start += 1
        # a numbered line's number is the proposal's label, not part of its text
        unnumbered = next((match.group(match.lastindex) for match in (SUB.match(line), TOP.match(line),
                                                                       ROMAN_ITEM.match(line)) if match), line)
        found = next((candidate for candidate in (line, unnumbered) if stream.startswith(candidate, start)), None)
        if found is not None:
            in_sections += size
            cursor, continues_leftover = start + len(found), False
            continue
        heading = unnumbered.lower()
        if heading in contexts:
            in_context += size
            continues_leftover = False
            continue
        if continues_leftover and leftovers[-1].page == page:
            leftovers[-1].text += " " + line
        else:
            leftovers.append(Leftover(page, line))
        continues_leftover = True
    return Coverage(total, in_sections, in_context, devanagari, leftovers)


MAX_MAKER_NOTE = 2000          # the backend's limit (ImportService.MAX_MAKER_NOTE)


def import_body(document_id: str, proposals: list[Proposal], regulation_id: str | None = None,
                new_regulation: dict | None = None) -> dict:
    """The body of POST /api/imports for the proposals: one item per proposal with its verbatim text and page, the
    splitter's notes as the maker's note for the checker. Exactly one of regulation_id (a new version of an existing
    regulation) and new_regulation (regulatorCode, citation, title, url, optional docType, publishedDate,
    effectiveDate). Nothing is retired: which sections a new version repeals is a reviewer's call."""
    if (regulation_id is None) == (new_regulation is None):
        raise ValueError("give exactly one of regulation_id and new_regulation")
    items = []
    for proposal in proposals:
        note = "; ".join(proposal.notes) or None
        if note is not None and len(note) > MAX_MAKER_NOTE:
            note = note[:MAX_MAKER_NOTE - 3] + "..."
        items.append({"section": proposal.section, "verbatimText": proposal.text, "page": proposal.page,
                      "matchRequirementId": None, "new": None, "correctedFromOcr": None, "makerNote": note})
    return {"documentId": document_id, "regulationId": regulation_id, "newRegulation": new_regulation,
            "items": items, "retireSections": []}
