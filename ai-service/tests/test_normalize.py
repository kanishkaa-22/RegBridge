import pytest

from regbridge_ai.text.normalize import BOILERPLATE, sentences, strip_boilerplate, terms, words


@pytest.mark.parametrize("pattern_index, text", [
    (0, "[FICTITIOUS TEXT FOR TESTING] The insurer shall"),
    (0, "[SYNTHETIC LEARNING DEMO] Every insurer"),
    (1, "SYNTHETIC SAMPLE FORM - NOT A REAL INSURANCE FORM. CVP-W01"),
    (2, "SYNTHETIC RATE TABLE - ILLUSTRATIVE ONLY. Own Damage Rates"),
    (3, "SYNTHETIC INTERNAL GUIDELINE. Grievance Redressal"),
])
def test_boilerplate_patterns_match_their_markers(pattern_index, text):
    assert BOILERPLATE[pattern_index].search(text)


@pytest.mark.parametrize("text", [
    "[Fictitious text] lower case is not a marker",
    "[NOTE] The insurer shall",
    "A SYNTHETIC SAMPLE of fibres",                  # the word alone is not the marker
    "SYNTHETIC RATE TABLE without the full stop",
])
def test_boilerplate_patterns_leave_ordinary_text_alone(text):
    assert all(not p.search(text) for p in BOILERPLATE)


def test_strip_boilerplate_keeps_the_meaningful_text():
    assert strip_boilerplate("SYNTHETIC INTERNAL GUIDELINE. Resolve within 15 days.") == "Resolve within 15 days."
    assert strip_boilerplate("[FICTITIOUS TEXT FOR TESTING] The insurer shall") == "The insurer shall"


def test_sentences_split_on_full_stops_and_semicolons_before_a_capital_or_digit():
    text = ("Appoint a surveyor within 72 hours; report within 21 days. Settle within 30 days. "
            "Rs. 2,000 is the minimum premium, e.g. for 2.5 tonnes. No. 4 applies; see Para. 3.")
    assert sentences(text) == [
        "Appoint a surveyor within 72 hours; report within 21 days.",   # "; report" is lower case: one sentence
        "Settle within 30 days.",
        "Rs. 2,000 is the minimum premium, e.g. for 2.5 tonnes.",       # abbreviations and decimals don't split
        "No. 4 applies; see Para. 3.",
    ]


def test_sentences_ignore_empty_pieces():
    assert sentences("  ") == []
    assert sentences("One. Two.") == ["One.", "Two."]


def test_words_and_terms():
    assert words("Free-look period of 15 days") == ["free", "look", "period", "of", "15", "days"]
    assert terms("The insurer shall resolve grievances") == ["insur", "resolv", "grievanc"]
