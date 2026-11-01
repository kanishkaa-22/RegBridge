"""The cross-check against an independent extraction (pdftotext), with the joined words a dry run of the master
circular showed, and the splitter's handling of a doubled line-end hyphen ("e--" / "proposal")."""
import json

import httpx
import respx

from regbridge_ai import cli, crosscheck, sections
from regbridge_ai.sections import Proposal, split

# pdftotext's text of a passage (fictitious wording around the circular's own phrases)
PDFTOTEXT = """All prospects or policyholders shall be treated equitably,
honestly and fairly at all stages of their relationship; they are provided with clear information and are kept
informed. in case of life insurance, whether the product is participating (with-profits) or non-
participating. savings related life insurance products. acknowledgements issued at once. responsible for
the solicitation process; requirements are clearly spelt out. The insurer shall also pay penal interest as
per the format in Master Circular. create an e-proposal form."""

# the words of the reported dry run: joined, and a doubled hyphen
JOINED = {"Para 2": "honestly and fairlyat all stages", "Para 2.3": "information andare kept informed.",
          "Para 3.11": "participating (with-profits)or non-participating.",
          "Para 5.1": "savings related life insuranceproducts.", "Para 6.2": "acknowledgementsissued at once.",
          "Para 7": "responsible for thesolicitation process;", "Para 7.6": "requirements are clearlyspelt out.",
          "Para 25.2": "The insurer shallalso pay penal interest", "Para 26.4": "as per the format inMaster Circular.",
          "Para 14.1": "create an e--proposal form."}


def test_every_joined_word_of_the_reported_dry_run_is_named_with_pdftotexts_words():
    reference = crosscheck.Reference.of(PDFTOTEXT)
    warnings = crosscheck.check([Proposal(section, text, 1) for section, text in JOINED.items()], reference)
    found = {(w.section, w.word, w.hint) for w in warnings}
    assert found == {("Para 2", "fairlyat", "fairly at"), ("Para 2.3", "andare", "and are"),
                     ("Para 3.11", "with-profits)or", "(with-profits) or"),
                     ("Para 5.1", "insuranceproducts", "insurance products."),
                     ("Para 6.2", "acknowledgementsissued", "acknowledgements issued"),
                     ("Para 7", "thesolicitation", "the solicitation"), ("Para 7.6", "clearlyspelt", "clearly spelt"),
                     ("Para 25.2", "shallalso", "shall also"), ("Para 26.4", "inMaster", "in Master"),
                     ("Para 14.1", "e--proposal", "")}
    assert warnings[0].text() == ('cross-check: "fairlyat" in the text is not in pdftotext\'s text '
                                  '(pdftotext has "fairly at"): check the page')


def test_correct_words_pass_including_a_word_broken_at_a_line_end_and_context_is_checked_too():
    reference = crosscheck.Reference.of(PDFTOTEXT)
    right = Proposal("Para 2", "All prospects or policyholders shall be treated equitably, honestly and fairly at all "
                                "stages of their relationship;", 1,
                     context=[{"kind": "lead_in", "label": "Para 3", "text": "create an e-proposal form."}])
    hyphen = Proposal("Para 3.11", "whether the product is participating (with-profits) or non-participating.", 1)
    wrong_context = Proposal("Para 3.1", "create an e-proposal form.", 1,
                             context=[{"kind": "heading", "label": "Para 3", "text": "Prospectusx"}])
    warnings = crosscheck.check([right, hyphen, wrong_context], reference)
    assert [(w.section, w.where, w.word) for w in warnings] == [("Para 3.1", "context (Para 3 heading)", "Prospectusx")]
    # pdftotext's own line-end hyphen: the word is accepted joined with or without it
    assert {"non-participating", "nonparticipating"} <= reference.words
    nonhyphen = crosscheck.Reference.of("non-participating at a line end is nonparticipating here")
    assert crosscheck.check([Proposal("x", "noncompliant", 1)], nonhyphen)[0].hint == ""


def test_the_splitter_drops_a_line_end_hyphen_after_a_hyphen_and_notes_it():
    def page(number, *lines):
        return {"page": number, "text": "\n".join(lines)}
    pages = [page(1, "14. Every insurer shall create an e--", "proposal form similar to the physical one."),
             page(2), page(3)]
    proposals, _ = split(pages)
    assert proposals[0].text == "Every insurer shall create an e-proposal form similar to the physical one."
    assert proposals[0].notes == ['line-end hyphen after a hyphen dropped in "e-proposal": check against the page']
    assert sections.coverage(pages, proposals).leftovers == []
    for text in ("e--", "co--"):
        assert sections.DOUBLE_LINE_END_HYPHEN.search(text), text
    for text in ("e-", "e---x", "1--", "e-- "):
        assert not sections.DOUBLE_LINE_END_HYPHEN.search(text), text


def test_find_pdftotext_prefers_what_it_is_given(tmp_path):
    given = tmp_path / "pdftotext.exe"
    given.write_bytes(b"")
    assert crosscheck.find_pdftotext(str(given)) == str(given)
    assert crosscheck.find_pdftotext(str(tmp_path / "missing.exe")) is None


BASE = "http://backend.test"
KEY = "rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc"


@respx.mock
def test_propose_sections_with_pdf_reports_the_cross_check_and_puts_it_in_the_notes(capsys, monkeypatch, tmp_path):
    monkeypatch.setenv("REGBRIDGE_AI_BACKEND_URL", BASE)
    monkeypatch.setenv("REGBRIDGE_AI_API_KEY", KEY)
    respx.get(f"{BASE}/api/environment").mock(return_value=httpx.Response(200, json={
        "dataKind": "synthetic", "otherEnvironmentUrl": None, "singleOperator": None, "synthetic": True}))
    respx.get(f"{BASE}/api/documents/doc-1/pages").mock(return_value=httpx.Response(200, json={
        "items": [{"pageNumber": 7, "textSource": "text_layer", "synthetic": True,
                   "text": "25. The insurer shallalso pay penal interest."}],
        "page": 0, "size": 100, "totalItems": 1, "totalPages": 1, "hasNext": False, "sort": ["pageNumber,asc"]}))
    pdf = tmp_path / "circular.pdf"
    pdf.write_bytes(b"%PDF-1.4 fictitious")
    monkeypatch.setattr(crosscheck, "find_pdftotext", lambda explicit: "pdftotext")
    monkeypatch.setattr(crosscheck, "pdftotext", lambda exe, path, first, last: PDFTOTEXT)

    assert cli.main(["propose-sections", "doc-1", "--pdf", str(pdf)]) == 0
    out = capsys.readouterr().out
    assert "cross-check against pdftotext (circular.pdf, SHA-256 " in out
    assert '"shallalso" in the text is not in pdftotext\'s text (pdftotext has "shall also")' in out

    assert cli.main(["propose-sections", "doc-1", "--pdf", str(pdf), "--json"]) == 0
    body = json.loads(capsys.readouterr().out)
    assert body["crossCheck"]["warnings"][0]["word"] == "shallalso"
    assert any("cross-check" in note for note in body["proposals"][0]["notes"])

    monkeypatch.setattr(crosscheck, "find_pdftotext", lambda explicit: None)
    assert cli.main(["propose-sections", "doc-1", "--pdf", str(pdf)]) == 2
    assert "pdftotext not found" in capsys.readouterr().err
