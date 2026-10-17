import pytest

from regbridge_ai.text.quantities import AMOUNT, DURATION, PERCENT, parse_number, quantities


@pytest.mark.parametrize("text, number, unit", [
    ("within 14 days", "14", "days"),
    ("within fourteen days", "fourteen", "days"),
    ("within seventy-two hours", "seventy-two", "hours"),
    ("within twenty one days", "twenty one", "days"),
    ("within 3 working days", "3", "days"),
    ("for 1 year", "1", "year"),
    ("after six months", "six", "months"),
    ("within 2.5 weeks", "2.5", "weeks"),
])
def test_duration_matches(text, number, unit):
    m = DURATION.search(text)
    assert m and m.group("num") == number and m.group("unit") == unit


@pytest.mark.parametrize("text", [
    "within days",                 # no number
    "15 daysworth",                # unit must end at a word boundary
    "someone days",                # "one" inside a word is not a number
    "a 15-day period",             # hyphenated adjective: not a duration phrase
])
def test_duration_does_not_match(text):
    assert DURATION.search(text) is None


@pytest.mark.parametrize("text, number", [
    ("bank rate plus 2%", "2"),
    ("two per cent above the bank rate", "two"),
    ("fifteen percent", "fifteen"),
    ("a 2.5 % loading", "2.5"),
    ("15 percent", "15"),
])
def test_percent_matches(text, number):
    m = PERCENT.search(text)
    assert m and m.group("num") == number


@pytest.mark.parametrize("text", ["2 per person", "percentage of claims", "the per cent sign"])
def test_percent_does_not_match(text):
    assert PERCENT.search(text) is None


@pytest.mark.parametrize("text, number, scale", [
    ("₹15 lakh", "15", "lakh"),
    ("Rs. 2,000", "2,000", None),
    ("INR 1,00,000", "1,00,000", None),
    ("Rs 5 crore", "5", "crore"),
])
def test_amount_with_currency_matches(text, number, scale):
    m = AMOUNT.search(text)
    assert m and m.group("num") == number and m.group("scale") == scale


def test_amount_with_scale_only_matches():
    m = AMOUNT.search("turnover above 100 crore")
    assert m and m.group("num2") == "100" and m.group("scale2") == "crore"


@pytest.mark.parametrize("text", ["15 days", "Rsvp by Friday", "INRA 15", "lakhs of people"])
def test_amount_does_not_match(text):
    assert AMOUNT.search(text) is None


@pytest.mark.parametrize("text, value", [
    ("14", 14), ("2.5", 2.5), ("2,000", 2000), ("1,00,000", 100000), ("fourteen", 14),
    ("seventy-two", 72), ("twenty one", 21), ("Fifteen", 15),
])
def test_parse_number(text, value):
    assert parse_number(text) == value


def test_quantities_have_anchor_bound_and_display():
    qs = quantities("Where a survey is required, the insurer shall appoint a surveyor within seventy-two hours of the "
                    "intimation of the claim, and the surveyor shall submit the report within fifteen days of appointment.")
    assert [(q.display, q.anchor, q.bound) for q in qs] == [("72 hours", "appoint", "max"), ("15 days", "submit", "max")]


def test_anchors_stay_within_their_sentence():
    qs = quantities("Resolve every grievance. Keep records for 3 years.")
    assert [(q.display, q.anchor) for q in qs] == [("3 years", None)]


def test_bounds():
    assert quantities("refund within seven days")[0].bound == "max"
    assert quantities("not later than 30 days")[0].bound == "max"
    assert quantities("a discount not exceeding fifteen per cent")[0].bound == "max"
    assert quantities("a term of at least one year")[0].bound == "min"
    assert quantities("interest at a rate of two per cent above the bank rate")[0].bound is None


def test_amounts_and_percentages_are_not_counted_twice():
    qs = quantities("Personal accident cover of ₹15 lakh; interest at bank rate plus 2%.")
    assert [(q.kind, q.display) for q in qs] == [("amount", "₹15 lakh"), ("percent", "2%")]
    assert qs[0].value == 1_500_000


def test_working_days_are_their_own_unit():
    q = quantities("Acknowledge every grievance within 3 working days.")[0]
    assert (q.unit, q.display, q.hours) == ("working day", "3 working days", None)
    assert quantities("within 3 days")[0].hours == 72
