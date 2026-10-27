"""The section splitter on made-up pages shaped like a bilingual IRDAI circular (never real text), and its patterns
with matching and non-matching examples."""
import httpx
import respx

from regbridge_ai import cli
from regbridge_ai import sections
from regbridge_ai.sections import split

HINDI = "".join(chr(c) for c in (0x0928, 0x093F, 0x092F, 0x092E))          # a Devanagari word, built from code points


def page(number, *lines, footer=True):
    body = list(lines) + ([f"{number} | {HINDI} / P a g e"] if footer else [])
    return {"page": number, "text": "\n".join(body)}


def labels(proposals):
    return [proposal.section for proposal in proposals]


# ---------------- patterns ----------------

def test_chapter_matches_a_heading_line_only():
    for line in ("CHAPTER III", "Chapter II", "chapter iv ", "CHAPTER XII"):
        assert sections.CHAPTER.match(line), line
    for line in ("CHAPTER III PROPOSAL", "Chapter-III", "Chapters", "See Chapter III."):
        assert not sections.CHAPTER.match(line), line


def test_stop_heading_matches_schedules_and_annexures():
    for line in ("SCHEDULE A- Citizens' Charter", "SCHEDULE B", "ANNEXURE 2", "Annexure 1 : BI for Linked"):
        assert sections.STOP_HEADING.match(line), line
    for line in ("Schedule B.", "as per Schedule D", "Annexure", "SCHEDULED visits"):
        assert not sections.STOP_HEADING.match(line), line


def test_numbered_paragraph_patterns():
    assert sections.TOP.match("12. Processing of the proposal").groups() == ("12", "Processing of the proposal")
    assert sections.SUB.match("12.3. The decision").groups() == ("12", "3", "The decision")
    assert sections.SUB.match("3.10 allowable riders").groups() == ("3", "10", "allowable riders")
    for line in ("12.3. The decision", "2024 at https://example.invalid", "15 days of receipt", "1.Text"):
        assert not sections.TOP.match(line), line
    for line in ("12. Heading", "12.3The decision", "1.2.3. Deep"):
        assert not sections.SUB.match(line), line


def test_roman_and_letter_items():
    for line in ("ii. nominations", "(iv) Details", "xii) more", "v. relevant provisions"):
        assert sections.ROMAN_ITEM.match(line), line
    for line in ("iiii. no", "ix the", "vi.text", "a. letter"):
        assert not sections.ROMAN_ITEM.match(line), line
    for line in ("a. all ages", "(b) Part B", "c) benefits"):
        assert sections.LETTER_ITEM.match(line), line
    for line in ("ab. two", "A. capital", "a.no space"):
        assert not sections.LETTER_ITEM.match(line), line


def test_line_end_hyphen_and_devanagari():
    assert sections.LINE_END_HYPHEN.search("non-")
    assert not sections.LINE_END_HYPHEN.search("2024-")
    assert not sections.LINE_END_HYPHEN.search("a - ")
    assert sections.is_devanagari(f"{HINDI} {HINDI} / To")
    assert not sections.is_devanagari("All Life Insurers")
    assert not sections.is_devanagari(f"1. {HINDI} / Background and more English words here")


# ---------------- splitting ----------------

def test_paragraphs_sub_paragraphs_and_roman_items_get_labels_and_context():
    proposals, notes = split([
        page(1, "CHAPTER III", "PROPOSAL FOR SALE OF POLICIES",
             "8. Matters to be included in proposal form", "Every proposal form shall contain provisions to capture:",
             "i. relevant information to underwrite the risks;", "ii. nominations as per regulation 18;",
             "9. Insurers shall consider the exit option.", f"{HINDI} {HINDI} {HINDI}"),
        page(2, "10. Processing of the proposal:", "10.1. Proposals shall be processed with speed.",
             "10.2. Requirements shall be called for at one time.", "a. not piecemeal;", "b. in writing."),
        page(3), page(4),
    ])

    assert labels(proposals) == ["Para 8", "Para 8(i)", "Para 8(ii)", "Para 9", "Para 10.1", "Para 10.2"]
    assert proposals[0].context == "Chapter III - Proposal for sale of policies"
    assert proposals[0].text == "Matters to be included in proposal form Every proposal form shall contain provisions to capture:"
    assert proposals[2].text == "nominations as per regulation 18;"
    assert proposals[2].context.startswith("Chapter III - Proposal for sale of policies; Para 8: Matters to be included")
    assert proposals[5].text == "Requirements shall be called for at one time. a. not piecemeal; b. in writing."
    assert (proposals[4].page, proposals[5].page) == (2, 2)
    assert "Para 10" not in labels(proposals), "a heading over its sub-paragraphs is context"
    assert proposals[4].context.endswith("Para 10: Processing of the proposal:")
    assert notes == []


def test_side_headings_are_context_and_never_text_of_the_paragraph_before():
    proposals, _ = split([
        page(1, "17.3. Any inconsistency shall be addressed in a time bound manner.", "Use of Digilocker facility",
             "18. Insurers shall enable their IT systems to interact with the Digilocker."),
        page(2, "CHAPTER V", "Servicing of Policyholders and Settlement of Claims", "Servicing of Policyholders",
             "19. All insurers shall establish appropriate infrastructure."),
        page(3),
    ])
    by_label = {proposal.section: proposal for proposal in proposals}
    assert by_label["Para 18"].text == "Insurers shall enable their IT systems to interact with the Digilocker."
    assert by_label["Para 18"].context == "Use of Digilocker facility"
    assert not any("Use of Digilocker facility" in proposal.text for proposal in proposals)
    assert by_label["Para 19"].context == "Chapter V - Servicing of policyholders and settlement of claims; Servicing of Policyholders"


def test_repeated_footers_are_dropped_across_a_page_break_and_line_end_hyphens_are_kept_and_noted():
    proposals, _ = split([
        page(1, "1. Every proposal shall be", "acknowledged in writing and decided without un-"),
        page(2, "due delay, and the decision shall be com-", "municated to the proposer."),
        page(3, "2. Next."),
    ])
    assert proposals[0].text == ("Every proposal shall be acknowledged in writing and decided without un-due delay, "
                                 "and the decision shall be com-municated to the proposer.")
    assert proposals[0].notes == ['line-end hyphen kept in "un-due": check against the page',
                                  'line-end hyphen kept in "com-municated": check against the page']


def test_numbers_out_of_sequence_are_text_and_letter_i_after_h_is_not_roman():
    proposals, notes = split([
        page(1, "1. Products shall cater to:", "a. all ages;", "b. all regions;", "c. x;", "d. x;", "e. x;", "f. x;",
             "g. x;", "h. day care;", "i. homecare treatment.", "2. Second paragraph.", "4. A numbered line out of order."),
        page(2), page(3),
    ])
    assert labels(proposals) == ["Para 1", "Para 2"]
    assert proposals[0].text.endswith("h. day care; i. homecare treatment.")
    assert proposals[1].text == "Second paragraph. 4. A numbered line out of order."
    assert notes == ['page 1: "4. A numbered line out of order." is out of sequence; kept as text of Para 2']


def test_proposals_stop_at_a_schedule_and_at_a_repeal_chapter():
    proposals, notes = split([page(1, "1. First."), page(2, "SCHEDULE A- Citizens' Charter", "2. Not proposed.")])
    assert labels(proposals) == ["Para 1"]
    assert notes == ['stopped at page 2: "SCHEDULE A- Citizens\' Charter" (schedules and annexures are not proposed)']

    proposals, notes = split([page(1, "30. Last duty."),
                              page(2, "CHAPTER IX", "Repeal of the Guidelines and Circulars", "31. List of circulars")])
    assert labels(proposals) == ["Para 30"]
    assert "Chapter IX \"Repeal of the Guidelines and Circulars\"" in notes[0]


def test_a_side_heading_over_a_heading_only_paragraph_stays_in_its_sub_paragraphs_context():
    proposals, _ = split([page(1, "CHAPTER VI", "Grievances", "Ombudsman Awards", "25. Awards",
                               "25.1. Awards shall be paid within 30 days.", "25.2. Interest shall be paid.")])
    assert labels(proposals) == ["Para 25.1", "Para 25.2"]
    assert proposals[0].context == "Chapter VI - Grievances; Ombudsman Awards; Para 25: Awards"


# ---------------- text coverage ----------------

def test_coverage_is_complete_when_every_line_is_in_a_section_or_a_heading():
    pages = [page(1, "CHAPTER III", "PROPOSAL", "Use of forms", "8. Every proposal shall be", "acknowledged with-",
                  "out delay.", "9. Matters:", "i. information;", f"{HINDI} {HINDI}"),
             page(2, "ii. nominations.", "10. Insurers shall reply."), page(3, "11. Last.")]
    proposals, _ = split(pages)
    covered = sections.coverage(pages, proposals)
    assert covered.leftovers == []
    assert covered.in_sections + covered.in_context == covered.total
    assert covered.in_context == sum(map(len, ("CHAPTERIII", "PROPOSAL", "Useofforms", "9.Matters:")))
    assert covered.devanagari == 2 * len(HINDI)
    assert covered.share == covered.in_sections / covered.total
    assert sections.Coverage(0, 0, 0, 0, []).share == 1.0


def test_coverage_lists_dropped_text_as_passages_per_page():
    pages = [page(1, "Section 2 Broad requirements to be complied with by the Insurers", "1. First duty.",
                  "2. Second duty."),
             page(2, "3. Third duty."), page(3, "4. Fourth duty.")]
    proposals, _ = split(pages)
    dropped = [proposal for proposal in proposals if proposal.section != "Para 2"]     # as if the splitter lost it
    covered = sections.coverage(pages, dropped)
    assert [(leftover.page, leftover.text) for leftover in covered.leftovers] == [
        (1, "Section 2 Broad requirements to be complied with by the Insurers"), (1, "2. Second duty.")]
    left_out = len("Section2BroadrequirementstobecompliedwithbytheInsurers") + len("2.Secondduty.")
    assert covered.in_sections == covered.total - left_out

    joined = sections.coverage([page(1, "1. First.", "Not numbered one.", "Not numbered two."), page(2), page(3)],
                               [sections.Proposal("Para 1", "First.", 1)])
    assert [leftover.text for leftover in joined.leftovers] == ["Not numbered one. Not numbered two."]


# ---------------- the CLI (dry run) ----------------

BASE = "http://backend.test"
KEY = "rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc"


@respx.mock
def test_propose_sections_prints_the_proposals_of_the_requested_pages(capsys, monkeypatch):
    monkeypatch.setenv("REGBRIDGE_AI_BACKEND_URL", BASE)
    monkeypatch.setenv("REGBRIDGE_AI_API_KEY", KEY)
    respx.get(f"{BASE}/api/environment").mock(return_value=httpx.Response(200, json={
        "dataKind": "synthetic", "otherEnvironmentUrl": None, "singleOperator": None, "synthetic": True}))
    route = respx.get(f"{BASE}/api/documents/doc-1/pages").mock(return_value=httpx.Response(200, json={
        "items": [{"pageNumber": 7, "textSource": "text_layer", "text": "8. Insurers shall reply within 14 days.",
                   "synthetic": True},
                  {"pageNumber": 8, "textSource": "none", "text": "", "synthetic": True}],
        "page": 0, "size": 100, "totalItems": 2, "totalPages": 1, "hasNext": False, "sort": ["pageNumber,asc"]}))

    assert cli.main(["propose-sections", "doc-1", "--from-page", "7", "--to-page", "8"]) == 0

    assert route.calls.last.request.url.params["from"] == "7" and route.calls.last.request.url.params["to"] == "8"
    out = capsys.readouterr().out
    assert "1 proposed sections from pages 7-7 (dry run: nothing submitted)" in out
    assert "Para 8" in out and "Insurers shall reply within 14 days." in out
    assert "text coverage: 100.0% of the text" in out and "leftover passages (in no proposed section): 0" in out

    assert cli.main(["propose-sections", "doc-1", "--sample", "1", "--seed", "7"]) == 0
    out = capsys.readouterr().out
    assert "random sample of 1 proposals to check against the PDF (--sample 1 --seed 7):" in out
    assert "Para 8 - page 7\n  Insurers shall reply within 14 days." in out
