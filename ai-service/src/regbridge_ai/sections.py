"""Proposed sections of a regulation document, from its extracted page text (GET /api/documents/{id}/pages).

Rules, tuned on the IRDAI master circular's English version (the reviewer edits every proposal before it is used):

* Lines repeated at the top or bottom of many pages (running headers, "142 | Page" footers; digits ignored) and lines
  that are mostly Devanagari (the Hindi version of a bilingual document) are dropped.
* A numbered paragraph ("8.", "12.3.") and each roman sub-item under it ("8(ii)") is a unit: the smallest numbered
  part that states one duty. Lettered points ("a.", "a)", "(a)"), bullets and notes stay inside their unit. "i." right
  after "h." is a letter, not a roman numeral. A number is a new paragraph only in sequence (8 after 7, 12.3 after
  12.2); anything else is a wrapped line of text, with a note.
* Headings are context, never section text (user, 2026-10-28): the chapter title, a side heading (a heading line just
  before a numbered paragraph, "Use of Digilocker facility"), and a paragraph's own heading, either its whole first
  line ("27. Life Verification Certification") or the start of it up to a colon or dash ("Fair treatment to
  customers: ..."). A cross-reference in a heading ("(refer Regulation 9 (c) of the Regulations)") becomes its own
  "refers to" piece. A heading has at most 12 words, starts with a capital, has no verb of duty or being and doesn't
  end like a sentence.
* A paragraph with items has a lead-in, its last sentence: an open one ("... at the time of sale:", "... shall
  endeavour to") belongs to the items only; a closed one ("Suitability assessment shall be done ...") is also the
  paragraph's own text. The paragraph is a section only if its own text (heading and open lead-in removed) states a
  duty: "A prospectus ... shall be legible ..." is; "13. Declaration" or "6.1. Every insurer shall ensure that:" isn't.
* Every proposal carries its context: chapter title, side heading, then each enclosing paragraph's heading,
  cross-reference and lead-in (outermost first), then its own heading and cross-reference; each piece as printed.
* A chapter heading ends the paragraph before it; a line outside any paragraph is noted, never attached.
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
DOUBLE_LINE_END_HYPHEN = re.compile(r"[A-Za-z]--$")
# a word of duty or being: a line with one is a sentence or a lead-in, never a heading
MODAL = re.compile(r"\b(?:shall|must|should|will|may|can|is|are|endeavou?r)\b", re.IGNORECASE)
# "Fair treatment to customers: All prospects ...", "Prospectus (refer ...)– A prospectus ..."
INLINE_HEADING = re.compile(r"^(?P<head>.{2,150}?)\s*[:–—]\s*(?P<rest>[A-Z‘“].*)$")
REFERENCE_START = re.compile(r"([(\[])\s*refer(?:s|ring)?\b", re.IGNORECASE)
SENTENCE_BREAK = re.compile(r"(?<=[.;])\s+(?=[A-Z‘“])")
UNCOVERED = re.compile(r"[^\0]+")
_LABEL = r"(?:(?i:CHAPTER)\s+[IVXL]+|\(?\d{1,2}(?:\.\d{1,2})*\.?\)?|\(?[ivxl]{1,6}[.)]|\(?[a-z][.)])"
NUMBERING = re.compile(rf"{_LABEL}(?:\s+{_LABEL})*")

EDGE_LINES = 3
HEADING_WORDS = 12


@dataclass
class Proposal:
    section: str
    text: str
    page: int
    context: list[dict] = field(default_factory=list)     # {"kind", "label", "text"}, each as printed
    notes: list[str] = field(default_factory=list)


@dataclass
class _Unit:
    section: str
    page: int
    lines: list[str]
    outer: list[dict]                # the chapter title and side heading of its top paragraph
    level: int                       # 0 = n., 1 = n.m., 2 = roman under either
    parent: _Unit | None = None
    children: int = 0
    notes: list[str] = field(default_factory=list)
    heading: str | None = None
    refers: str | None = None
    lead_in: str | None = None
    own: str = ""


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
    """A heading line (is_heading, not ending with a colon) just before a numbered paragraph or a chapter, e.g. "Use of
    Digilocker facility" or "General Principles governing issuance of life, General and Health insurance policies":
    context for that paragraph, never part of the text before it."""
    numbered = TOP.match(next_line) or SUB.match(next_line) or CHAPTER.match(next_line)
    numbered_itself = TOP.match(line) or SUB.match(line) or ROMAN_ITEM.match(line) or LETTER_ITEM.match(line)
    return bool(numbered) and is_heading(line) and not line.endswith(":") and not numbered_itself


def join(lines: list[str]) -> tuple[str, list[str]]:
    """The lines as one text; a line-end hyphen after a letter is kept (no space after it) and noted. A line-end hyphen
    after a hyphen ("e--" / "proposal", a word processor's break inside "e-proposal") is dropped, and noted."""
    text, notes = "", []
    for line in lines:
        if not text:
            text = line
        elif DOUBLE_LINE_END_HYPHEN.search(text) and line[:1].isalpha():
            text = text[:-1]
            word = (text.rsplit(" ", 1)[-1] + line.split(" ", 1)[0]).rstrip(".,;:)")
            notes.append(f"line-end hyphen after a hyphen dropped in \"{word}\": check against the page")
            text += line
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
    chapter: dict | None = None
    expect_title = False
    top: _Unit | None = None
    sub: _Unit | None = None
    current: _Unit | None = None
    last_letter = ""
    side_heading = ""
    lines = _lines(pages)
    for index, (page, line) in enumerate(lines):
        if STOP_HEADING.match(line):
            notes.append(f"stopped at page {page}: \"{line[:60]}\" (schedules and annexures are not proposed)")
            break
        chapter_match = CHAPTER.match(line)
        if chapter_match:
            chapter, expect_title = _piece("chapter", f"Chapter {chapter_match.group(1).upper()}", ""), True
            current, side_heading = None, ""     # a chapter ends the paragraph before it
            continue
        if expect_title:
            expect_title = False
            if not (TOP.match(line) or SUB.match(line)):    # the chapter's title, as printed
                if REPEAL_TITLE.match(line):
                    notes.append(f"stopped at page {page}: {chapter['label']} \"{line[:60]}\" (repealed circulars, "
                                 "not duties)")
                    break
                chapter = _piece("chapter", chapter["label"], line)
                continue
        if is_side_heading(line, lines[index + 1][1] if index + 1 < len(lines) else ""):
            side_heading = line                  # context for the paragraph that follows
            continue
        sub_match = SUB.match(line)
        top_match = TOP.match(line)
        roman = ROMAN_ITEM.match(line)
        letter = LETTER_ITEM.match(line)
        if sub_match and top is not None and int(sub_match.group(1)) == _number(top) \
                and int(sub_match.group(2)) == _last_sub(top, sub) + 1:
            sub = _Unit(f"Para {sub_match.group(1)}.{sub_match.group(2)}", page, [sub_match.group(3)], top.outer, 1,
                        top)
            top.children += 1
            current, last_letter = sub, ""
            units.append(sub)
        elif top_match and (top is None or int(top_match.group(1)) == _number(top) + 1):
            outer = [p for p in (chapter if chapter and chapter["text"] else None,
                                 _piece("heading", "Heading", side_heading) if side_heading else None) if p]
            top = _Unit(f"Para {top_match.group(1)}", page, [top_match.group(2)], outer, 0)
            sub, current, last_letter, side_heading = None, top, "", ""
            units.append(top)
        elif roman and top is not None and not (roman.group(1) == "i" and last_letter == "h") \
                and _is_next_roman(roman.group(1), current):
            parent = current.parent if current is not None and current.level == 2 else current
            item = _Unit(f"{parent.section}({roman.group(1)})", page, [roman.group(2)], top.outer, 2, parent)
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
    for unit in units:                           # parents come before their items
        _parts(unit)
        if unit.own and (not unit.children or MODAL.search(unit.own)):
            proposals.append(Proposal(unit.section, unit.own, unit.page, _context(unit), unit.notes))
        elif not unit.children:
            notes.append(f"{unit.section} has only a heading and no items; not proposed")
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


def _piece(kind: str, label: str, text: str) -> dict:
    return {"kind": kind, "label": label, "text": text}


def is_heading(text: str) -> bool:
    """A title rather than a sentence: 1 to 12 words, starting with a capital, no verb of duty or being, and not ending
    like a sentence or a list item ("Website", "Prospectus (refer Regulation 9 (c) of the Regulations)")."""
    text = text.strip().rstrip(":–—").strip()
    return 0 < len(text.split()) <= HEADING_WORDS and text[:1].isupper() and not MODAL.search(text) \
        and not text.endswith((".", ";", ","))


def split_heading(lines: list[str], has_items: bool) -> tuple[str | None, list[str]]:
    """The paragraph's heading and the lines after it. A heading is either its whole first line, followed by a line
    starting with a capital (or, over its items, alone): "27. Life Verification Certification" / "Insurers shall ...";
    or the start of its first line up to a colon or dash: "Fair treatment to customers: All prospects ..."."""
    first = lines[0]
    if is_heading(first) and ((len(lines) > 1 and lines[1][:1].isupper()) or (len(lines) == 1 and has_items)):
        return first, lines[1:]
    inline = INLINE_HEADING.match(first)
    if inline and is_heading(inline.group("head")):
        return inline.group("head"), [inline.group("rest"), *lines[1:]]
    return None, lines


def split_reference(heading: str) -> tuple[str, str | None]:
    """A cross-reference in brackets inside a heading, taken out as its own piece: "Prospectus (refer Regulation 9 (c)
    of the Regulations)" gives ("Prospectus", "refer Regulation 9 (c) of the Regulations"); nested brackets are
    balanced. Both parts stay text as printed."""
    match = REFERENCE_START.search(heading)
    if not match:
        return heading.strip().rstrip(":–—").strip(), None
    closing = {"(": ")", "[": "]"}[match.group(1)]
    depth, end = 0, None
    for i in range(match.start(), len(heading)):
        if heading[i] == match.group(1):
            depth += 1
        elif heading[i] == closing:
            depth -= 1
            if depth == 0:
                end = i
                break
    inner = heading[match.start() + 1:end] if end is not None else heading[match.start() + 1:]
    return heading[:match.start()].strip().rstrip(":–—").strip(), inner.strip()


def split_lead_in(text: str) -> tuple[str, str]:
    """(lead-in, own text) of a paragraph with items: the lead-in is its last sentence. An open one ("... at the time
    of sale:", "... shall endeavour to") belongs to the items only; a closed one ("... shall be done in case of ...")
    is also the paragraph's own text."""
    last = SENTENCE_BREAK.split(text)[-1]
    if last.endswith((".", ";")):
        return last, text
    return last, text[:len(text) - len(last)].rstrip()


def _parts(unit: _Unit) -> None:
    """Fills the unit's heading, cross-reference, lead-in and own text (the section's verbatim text, if any)."""
    heading, rest = split_heading(unit.lines, unit.children > 0) if unit.level < 2 else (None, unit.lines)
    if heading is not None:
        unit.heading, unit.refers = split_reference(heading)
    text, unit.notes = join(rest) if rest else ("", [])
    if unit.children and text:
        unit.lead_in, unit.own = split_lead_in(text)
    else:
        unit.own = text


def _context(unit: _Unit) -> list[dict]:
    """Chapter title and side heading, then each enclosing paragraph's heading, cross-reference and lead-in (outermost
    first), then the unit's own heading and cross-reference: every piece as printed, labelled."""
    chain, ancestor = [], unit.parent
    while ancestor is not None:
        chain.insert(0, ancestor)
        ancestor = ancestor.parent
    pieces = list(unit.outer)
    for node in chain:
        pieces += _own_pieces(node)
        if node.lead_in:
            pieces.append(_piece("lead_in", node.section, node.lead_in))
    return pieces + _own_pieces(unit)


def _own_pieces(unit: _Unit) -> list[dict]:
    return [p for p in (_piece("heading", unit.section, unit.heading) if unit.heading else None,
                        _piece("refers_to", unit.section, unit.refers) if unit.refers else None) if p]


def context_text(pieces: list[dict]) -> str:
    """The context as one line for people: "Chapter II: ...; Para 3 heading: Prospectus; ..."."""
    names = {"chapter": "", "heading": " heading", "refers_to": " refers to", "lead_in": " lead-in"}
    return "; ".join(p["text"] if p["label"] == "Heading" else f"{p['label']}{names[p['kind']]}: {p['text']}"
                     for p in pieces)


@dataclass
class Leftover:
    page: int
    text: str


@dataclass
class Coverage:
    """Where the text read ended up, in characters without spaces: inside a proposed section, in a context piece
    (headings, cross-references, lead-ins), numbering and punctuation between them, or left over. Repeated headers and
    footers are not counted; Devanagari lines (the Hindi version) are counted apart."""
    total: int
    in_sections: int
    in_context: int
    devanagari: int
    leftovers: list[Leftover]
    labels: int = 0

    @property
    def share(self) -> float:
        return self.in_sections / self.total if self.total else 1.0


def coverage(pages: list[dict], proposals: list[Proposal]) -> Coverage:
    """Checks the proposals against the pages independently of how the splitter built them. The text read is joined
    as the splitter joins it; each proposal's text must be found in it in reading order (else its characters stay
    uncovered), and each context piece where it last occurs before the first proposal that carries it. What is left
    is numbering ("3.1.", "CHAPTER III", "ii.") and punctuation between pieces, or a leftover passage: consecutive
    uncovered text on one page, so a dropped sentence shows up as itself."""
    text, page_at, devanagari = "", [], 0
    for page, line, kind in _read_lines(pages):
        line = WHITESPACE.sub(" ", line)
        if kind == "devanagari":
            devanagari += len(line.replace(" ", ""))
        if kind != "text":
            continue
        if text and DOUBLE_LINE_END_HYPHEN.search(text) and line[:1].isalpha():
            text, page_at = text[:-1], page_at[:-1]           # as join() does
        glue = "" if not text or LINE_END_HYPHEN.search(text) else " "
        page_at += [page] * (len(glue) + len(line))
        text += glue + line
    mark = [0] * len(text)                       # 0 uncovered, 1 section, 2 context
    cursor, first_use = 0, {}
    for proposal in proposals:
        at = text.find(proposal.text, cursor)
        if at < 0:
            continue
        for i in range(at, at + len(proposal.text)):
            mark[i] = 1
        cursor = at + len(proposal.text)
        for piece in proposal.context:
            first_use.setdefault((piece["kind"], piece["label"], piece["text"]), at)
    for (_, _, piece_text), before in first_use.items():
        at = text.rfind(piece_text, 0, before + len(piece_text))
        for i in range(max(at, 0), at + len(piece_text) if at >= 0 else 0):
            mark[i] = mark[i] or 2
    in_sections = sum(1 for i, c in enumerate(text) if mark[i] == 1 and c != " ")
    in_context = sum(1 for i, c in enumerate(text) if mark[i] == 2 and c != " ")
    labels, leftovers = 0, []
    uncovered = "".join(c if mark[i] == 0 else "\0" for i, c in enumerate(text))
    for match in UNCOVERED.finditer(uncovered):
        start = match.start()                    # one passage per page
        for i in range(match.start() + 1, match.end() + 1):
            if i < match.end() and page_at[i] == page_at[start]:
                continue
            passage = text[start:i].strip()
            tokens = passage.split()
            while len(tokens) > 1 and NUMBERING.fullmatch(tokens[-1]):     # the next paragraph's number
                labels += len(tokens.pop())
            passage = " ".join(tokens)
            words = [token for token in tokens if any(c.isalnum() for c in token)]
            if not words or NUMBERING.fullmatch(" ".join(words)):
                labels += len(passage.replace(" ", ""))
            else:
                leftovers.append(Leftover(page_at[start], passage))
            start = i
    total = len(text.replace(" ", ""))
    return Coverage(total, in_sections, in_context, devanagari, leftovers, labels)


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
                      "matchRequirementId": None, "new": None, "correctedFromOcr": None, "makerNote": note,
                      "context": proposal.context})
    return {"documentId": document_id, "regulationId": regulation_id, "newRegulation": new_regulation,
            "items": items, "retireSections": []}
