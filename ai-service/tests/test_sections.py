"""The section splitter on made-up pages shaped like a bilingual IRDAI circular (never real text), and its patterns
with matching and non-matching examples."""
import json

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

    # Para 8 is a heading and a lead-in only, Para 10 a heading: both are context of their items, never sections
    assert labels(proposals) == ["Para 8(i)", "Para 8(ii)", "Para 9", "Para 10.1", "Para 10.2"]
    by_label = {proposal.section: proposal for proposal in proposals}
    assert by_label["Para 8(ii)"].text == "nominations as per regulation 18;"
    assert by_label["Para 8(ii)"].context == [
        {"kind": "chapter", "label": "Chapter III", "text": "PROPOSAL FOR SALE OF POLICIES"},
        {"kind": "heading", "label": "Para 8", "text": "Matters to be included in proposal form"},
        {"kind": "lead_in", "label": "Para 8", "text": "Every proposal form shall contain provisions to capture:"}]
    assert by_label["Para 10.2"].text == ("Requirements shall be called for at one time. a. not piecemeal; "
                                          "b. in writing.")
    assert (by_label["Para 10.1"].page, by_label["Para 10.2"].page) == (2, 2)
    assert by_label["Para 10.1"].context[-1] == {"kind": "heading", "label": "Para 10",
                                                 "text": "Processing of the proposal"}
    assert notes == []


def test_a_heading_and_its_cross_reference_are_context_and_an_open_lead_in_belongs_to_the_items():
    """Shaped like the circular's Para 3: inline heading with a cross-reference, its own duty, a lead-in, items."""
    proposals, _ = split([
        page(1, "3. Prospectus (refer Regulation 9 (c) of the Regulations)– A prospectus of insurance",
             "product shall be legible. Minimum Information to be given at the time of sale:",
             "3.1. scope of benefits.", "3.2. extent of insurance cover.",
             "4. Life Verification Certification", "Insurers shall put in place biometric systems.",
             "5. Training:", "Insurer shall provide periodical training."),
        page(2), page(3),
    ])
    by_label = {proposal.section: proposal for proposal in proposals}
    assert by_label["Para 3"].text == "A prospectus of insurance product shall be legible."
    assert by_label["Para 3"].context == [
        {"kind": "heading", "label": "Para 3", "text": "Prospectus"},
        {"kind": "refers_to", "label": "Para 3", "text": "refer Regulation 9 (c) of the Regulations"}]
    assert by_label["Para 3.2"].text == "extent of insurance cover."
    assert by_label["Para 3.2"].context[-1] == {"kind": "lead_in", "label": "Para 3",
                                                "text": "Minimum Information to be given at the time of sale:"}
    assert by_label["Para 4"].text == "Insurers shall put in place biometric systems."
    assert by_label["Para 4"].context == [{"kind": "heading", "label": "Para 4",
                                           "text": "Life Verification Certification"}]
    assert by_label["Para 5"].context == [{"kind": "heading", "label": "Para 5", "text": "Training"}]


def test_a_closed_lead_in_stays_the_paragraphs_own_text_and_introduces_its_items():
    proposals, _ = split([page(1, "5. Suitability requirements for Life insurance products",
                               "5.1. Suitability assessment shall be done for savings products.",
                               "i. 'Suitability information' is the information of a prospect.",
                               "6.1. Every insurer shall ensure that:", "x"), page(2), page(3)])
    by_label = {proposal.section: proposal for proposal in proposals}
    assert by_label["Para 5.1"].text == "Suitability assessment shall be done for savings products."
    assert [piece["text"] for piece in by_label["Para 5.1(i)"].context] == [
        "Suitability requirements for Life insurance products",
        "Suitability assessment shall be done for savings products."]


def test_heading_patterns():
    for text in ("Website", "Training:", "Prospectus (refer Regulation 9 (c) of the Regulations)",
                 "General Principles governing issuance of life, General and Health insurance policies"):
        assert sections.is_heading(text), text
    for text in ("Every insurer shall ensure that:", "scope of benefits.", "Insurers shall endeavour to",
                 "Orders of Judicial bodies are to be complied", "one two three four five six seven eight nine ten "
                 "eleven twelve thirteen", "lowercase start"):
        assert not sections.is_heading(text), text
    for line, head in (("Fair treatment to customers: All prospects", "Fair treatment to customers"),
                       ("Prospectus (refer Regulation 9 (c))– A prospectus", "Prospectus (refer Regulation 9 (c))"),
                       ("Mis-selling : Insurers or distribution channels", "Mis-selling")):
        assert sections.INLINE_HEADING.match(line).group("head") == head, line
    for line in ("Mis-selling Insurers or channels", "Every insurer shall ensure that: all", "x"):
        assert not sections.INLINE_HEADING.match(line), line
    for text in ("Insurers shall do it", "it may be", "are to be paid", "shall endeavor to"):
        assert sections.MODAL.search(text), text
    for text in ("Shallow waters", "Benefit Illustration for Life insurance products", "Maybe",
                 "Matters to be included in proposal form"):
        assert not sections.MODAL.search(text), text


def test_cross_references_lead_ins_and_numbering():
    assert sections.split_reference("Prospectus (refer Regulation 9 (c) of the Regulations)") == (
        "Prospectus", "refer Regulation 9 (c) of the Regulations")
    assert sections.split_reference("Matters to be stated in policies [refer regulation 11(b)]") == (
        "Matters to be stated in policies", "refer regulation 11(b)")
    assert sections.split_reference("Training:") == ("Training", None)
    for text in ("(refer Regulation 9", "[ refers to 11(b)]", "(Referring to the Act)"):
        assert sections.REFERENCE_START.search(text), text
    for text in ("(reference number)", "refer to it", "(c) of the Regulations"):
        assert not sections.REFERENCE_START.search(text), text
    assert sections.split_lead_in("It shall be legible. Minimum Information:") == (
        "Minimum Information:", "It shall be legible.")
    assert sections.split_lead_in("Insurers shall endeavour to") == ("Insurers shall endeavour to", "")
    assert sections.split_lead_in("It shall be done. It is final.") == ("It is final.",
                                                                        "It shall be done. It is final.")
    assert sections.SENTENCE_BREAK.split("One. Two; Three") == ["One.", "Two;", "Three"]
    assert sections.SENTENCE_BREAK.split("i.e. this and 11.5 that") == ["i.e. this and 11.5 that"]
    for run in ("3.1.", "CHAPTER III", "Chapter IX", "ii.", "(a)", "12. 12.1.", "(iv)"):
        assert sections.NUMBERING.fullmatch(run), run
    for run in ("Second duty.", "3.1. scope", "CHAPTER", "abc."):
        assert not sections.NUMBERING.fullmatch(run), run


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
    assert by_label["Para 18"].context == [{"kind": "heading", "label": "Heading",
                                            "text": "Use of Digilocker facility"}]
    assert not any("Use of Digilocker facility" in proposal.text for proposal in proposals)
    assert by_label["Para 19"].context == [
        {"kind": "chapter", "label": "Chapter V", "text": "Servicing of Policyholders and Settlement of Claims"},
        {"kind": "heading", "label": "Heading", "text": "Servicing of Policyholders"}]
    assert sections.context_text(by_label["Para 19"].context) == (
        "Chapter V: Servicing of Policyholders and Settlement of Claims; Servicing of Policyholders")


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
    assert proposals[0].context == [{"kind": "chapter", "label": "Chapter VI", "text": "Grievances"},
                                    {"kind": "heading", "label": "Heading", "text": "Ombudsman Awards"},
                                    {"kind": "heading", "label": "Para 25", "text": "Awards"}]


# ---------------- text coverage ----------------

def test_coverage_is_complete_when_every_line_is_in_a_section_or_a_heading():
    pages = [page(1, "CHAPTER III", "PROPOSAL", "Use of forms", "8. Every proposal shall be", "acknowledged with-",
                  "out delay.", "9. Matters:", "i. information;", f"{HINDI} {HINDI}"),
             page(2, "ii. nominations.", "10. Insurers shall reply."), page(3, "11. Last.")]
    proposals, _ = split(pages)
    covered = sections.coverage(pages, proposals)
    assert covered.leftovers == []
    assert covered.in_sections + covered.in_context + covered.labels == covered.total
    assert covered.in_context == sum(map(len, ("PROPOSAL", "Useofforms", "Matters")))
    assert covered.labels == sum(map(len, ("CHAPTERIII", "8.", "9.", ":", "i.", "ii.", "10.", "11.")))
    assert covered.devanagari == 2 * len(HINDI)
    assert covered.share == covered.in_sections / covered.total
    assert sections.Coverage(0, 0, 0, 0, []).share == 1.0


def test_coverage_lists_dropped_text_as_passages_per_page():
    pages = [page(1, "Section 2: these duties apply to every insurer.", "1. First duty.",
                  "2. Second duty."),
             page(2, "3. Third duty."), page(3, "4. Fourth duty.")]
    proposals, _ = split(pages)
    dropped = [proposal for proposal in proposals if proposal.section != "Para 2"]     # as if the splitter lost it
    covered = sections.coverage(pages, dropped)
    assert [(leftover.page, leftover.text) for leftover in covered.leftovers] == [
        (1, "Section 2: these duties apply to every insurer."), (1, "2. Second duty.")]
    left_out = len("Section2:thesedutiesapplytoeveryinsurer.") + len("2.Secondduty.")
    assert covered.in_sections == covered.total - left_out - len("1.3.4.")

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
    assert "text coverage: 93.9% of the text (31 of 33 characters" in out and "2 numbering and punctuation" in out
    assert "leftover passages (in no proposed section): 0" in out

    assert cli.main(["propose-sections", "doc-1", "--sample", "1", "--seed", "7"]) == 0
    out = capsys.readouterr().out
    assert "random sample of 1 proposals to check against the PDF (--sample 1 --seed 7):" in out
    assert "Para 8 - page 7\n  TEXT     Insurers shall reply within 14 days." in out


# ---------------- submitting (b4: the AI service as maker of an import batch) ----------------

def test_import_body_has_one_item_per_proposal_with_its_notes_and_exactly_one_target():
    proposals = [sections.Proposal("Para 1", "First duty.", 3),
                 sections.Proposal("Para 2", "com-municated.", 4, notes=["line-end hyphen kept", "second note"]),
                 sections.Proposal("Para 3", "Long.", 5, notes=["x" * 3000])]
    body = sections.import_body("doc-1", proposals, regulation_id="reg-1")
    assert body["documentId"] == "doc-1" and body["regulationId"] == "reg-1" and body["newRegulation"] is None
    assert body["retireSections"] == []
    assert body["items"][0] == {"section": "Para 1", "verbatimText": "First duty.", "page": 3,
                                "matchRequirementId": None, "new": None, "correctedFromOcr": None, "makerNote": None,
                                "context": []}
    assert body["items"][1]["makerNote"] == "line-end hyphen kept; second note"
    long_note = body["items"][2]["makerNote"]
    assert len(long_note) == sections.MAX_MAKER_NOTE and long_note.endswith("...")
    for target in ({}, {"regulation_id": "reg-1", "new_regulation": {"citation": "x"}}):
        try:
            sections.import_body("doc-1", proposals, **target)
            raise AssertionError(f"accepted {target}")
        except ValueError as error:
            assert "exactly one" in str(error)


def _backend(monkeypatch):
    monkeypatch.setenv("REGBRIDGE_AI_BACKEND_URL", BASE)
    monkeypatch.setenv("REGBRIDGE_AI_API_KEY", KEY)
    respx.get(f"{BASE}/api/environment").mock(return_value=httpx.Response(200, json={
        "dataKind": "synthetic", "otherEnvironmentUrl": None, "singleOperator": None, "synthetic": True}))
    return respx.get(f"{BASE}/api/documents/doc-1/pages").mock(return_value=httpx.Response(200, json={
        "items": [{"pageNumber": 7, "textSource": "text_layer", "synthetic": True,
                   "text": "8. Insurers shall reply within 14 days and the decision shall be com-\nmunicated."}],
        "page": 0, "size": 100, "totalItems": 1, "totalPages": 1, "hasNext": False, "sort": ["pageNumber,asc"]}))


@respx.mock
def test_submit_creates_an_import_for_a_new_regulation_and_reports_it(capsys, monkeypatch):
    _backend(monkeypatch)
    created = respx.post(f"{BASE}/api/imports").mock(return_value=httpx.Response(201, json={
        "id": "batch-1", "status": "pending", "origin": "ai_suggested",
        "counts": {"new": 1, "changed": 0, "unchanged": 0, "retire": 0},
        "items": [{"verbatim": {"status": "found"}}]}))

    assert cli.main(["propose-sections", "doc-1", "--submit", "--regulator-code", "SYN-IRA", "--citation", "SYN/1",
                     "--title", "[FICTITIOUS] Circular", "--url", "https://regulator.example.invalid/1",
                     "--effective-date", "2026-01-01"]) == 0

    body = json.loads(created.calls.last.request.content)
    assert body["newRegulation"] == {"regulatorCode": "SYN-IRA", "citation": "SYN/1", "title": "[FICTITIOUS] Circular",
                                     "url": "https://regulator.example.invalid/1", "docType": None,
                                     "publishedDate": None, "effectiveDate": "2026-01-01"}
    assert body["regulationId"] is None
    assert body["items"] == [{"section": "Para 8", "page": 7, "matchRequirementId": None, "new": None,
                              "correctedFromOcr": None,
                              "verbatimText": "Insurers shall reply within 14 days and the decision shall be "
                                              "com-municated.",
                              "makerNote": 'line-end hyphen kept in "com-municated": check against the page',
                              "context": []}]
    out = capsys.readouterr().out
    assert "1 proposed sections from pages 7-7 (submitting them as an import for a reviewer)" in out
    assert ("import batch-1 created (pending, ai_suggested): 1 new, 0 changed, 0 unchanged; verbatim check: found 1. "
            "A reviewer checks and decides it at /imports/batch-1.") in out


@respx.mock
def test_submit_needs_a_target_and_reports_a_refusal(capsys, monkeypatch):
    pages = _backend(monkeypatch)

    assert cli.main(["propose-sections", "doc-1", "--submit", "--citation", "SYN/1"]) == 2
    assert "--regulator-code, --title, --url" in capsys.readouterr().err
    assert cli.main(["propose-sections", "doc-1", "--submit", "--regulation-id", "reg-1", "--title", "x"]) == 2
    assert "leave out the new regulation's fields" in capsys.readouterr().err
    assert not pages.called

    respx.post(f"{BASE}/api/imports").mock(return_value=httpx.Response(409, json={
        "type": "urn:regbridge:problem:import-pending-exists", "title": "Import pending",
        "detail": "Regulation SYN/1 already has a pending import (b-0); confirm, reject or cancel it first."}))
    assert cli.main(["propose-sections", "doc-1", "--submit", "--regulation-id", "reg-1"]) == 1
    assert "already has a pending import" in capsys.readouterr().err
