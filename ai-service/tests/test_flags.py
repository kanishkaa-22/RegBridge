import pytest

from regbridge_ai.flags import EXCLUSION, MAX_FLAG_LENGTH, SCOPE, check_quantities, check_scope, line_of
from regbridge_ai.text.quantities import quantities


@pytest.mark.parametrize("text, term", [
    ("a general insurance policy, other than a motor insurance policy, shall", "motor"),
    ("except health insurance policies", "health"),
    ("excepting for the marine cargo policies", "marine cargo"),
    ("excluding travel policies", "travel"),
    ("This regulation does not apply to fire insurance policies", "fire"),
    ("shall not apply to an employees' compensation policy", "employees' compensation"),
])
def test_exclusion_matches(text, term):
    m = EXCLUSION.search(text)
    assert m and m.group("term") == term


@pytest.mark.parametrize("text", [
    "every general insurance policy shall have a free-look period",   # no exclusion phrase
    "other than as provided in Regulation 4",                          # not about a policy
    "excluding stamp duty",                                            # no policy
])
def test_exclusion_does_not_match(text):
    assert EXCLUSION.search(text) is None


@pytest.mark.parametrize("text, term", [
    ("Every insurer issuing a motor insurance policy shall issue", "motor"),
    ("in respect of health insurance policies", "health"),
    ("applicable to all marine insurance policies", "marine"),
    ("Benefit Illustration for Life insurance products", "Life"),
    ("Every Insurer carrying on life insurance business shall provide", "life"),
    ("for a health insurance product", "health"),
])
def test_scope_matches(text, term):
    m = SCOPE.search(text)
    assert m and m.group("term") == term


@pytest.mark.parametrize("text", [
    "Every insurer issuing a certificate of insurance",     # not "<line> insurance policy"
    "for the period of cover",
    "issuing a motor policy",                               # "insurance" is required for scope
    "for life insurance companies",                         # not a policy, product or line of business
    "carrying on insurance business",                       # no line named
])
def test_scope_does_not_match(text):
    assert SCOPE.search(text) is None


def check(requirement: str, artifact: str):
    return check_quantities(quantities(requirement), quantities(artifact))


def test_the_cgl_g02_grievance_conflict_is_flagged_in_the_seed_format():
    c = check("The insurer shall resolve every grievance within fourteen days of its receipt and, where rejected, "
              "shall inform the complainant.",
              "Acknowledge every grievance within 3 working days. Resolve within 15 days of receipt.")
    assert c.conflicts == ["number_mismatch: 15 days vs 14 days"]
    assert c.agree == [] and c.stricter == []


def test_equal_figures_written_differently_agree():
    c = check("resolve every grievance within fourteen days", "Resolve within 14 days; if rejected, give reasons.")
    assert [(r.display, r.anchor) for r, _ in c.agree] == [("14 days", "resolve")]
    assert c.conflicts == []
    assert check("appoint a surveyor within seventy-two hours", "Appoint a surveyor within 3 days.").agree   # 72 h = 3 days
    assert check("interest at a rate of two per cent above the bank rate", "interest at bank rate plus 2%").agree


def test_a_stricter_artifact_is_a_note_not_a_flag():
    c = check("appoint a surveyor within seventy-two hours", "Appoint a surveyor within 48 hours of claim intimation.")
    assert c.conflicts == []
    assert c.stricter == ["stricter than required: 48 hours vs 72 hours (appoint)"]


def test_working_days_against_days_is_a_unit_mismatch():
    c = check("acknowledge every grievance within three days", "Acknowledge every grievance within 3 working days.")
    assert c.conflicts == ["unit_mismatch: 3 working days vs 3 days (acknowledge)"]


def test_figures_for_other_duties_or_without_a_duty_are_not_compared():
    assert check("resolve within fourteen days", "Acknowledge within 15 days.").conflicts == []
    assert check("keep records for 3 years", "keep records for 5 years").conflicts == []   # no anchor


def test_amounts_and_percentages():
    assert check("a discount not exceeding fifteen per cent", "a discount of up to 20%").conflicts == \
        ["percentage_mismatch: 20% vs 15%"]
    assert check("cover of at least ₹15 lakh", "cover of ₹10 lakh").conflicts == \
        ["amount_mismatch: ₹10 lakh vs ₹15 lakh"]
    assert check("cover of at least ₹15 lakh", "cover of ₹20 lakh").stricter


def test_scope_and_exclusion_against_the_product_line():
    free_look = "Every policyholder of a general insurance policy, other than a motor insurance policy, shall have"
    motor_only = "Every insurer issuing a motor insurance policy shall issue a certificate of insurance"
    excluded = check_scope(free_look, "Regulation 6(1)", "SYN-CVP", "motor_commercial")
    assert (excluded.fit, excluded.excluded) == (-1, True)
    assert excluded.flags == ("possible_exclusion: Regulation 6(1) excludes motor insurance policies; "
                              "SYN-CVP is motor_commercial",)
    assert check_scope(free_look, "Regulation 6(1)", "SYN-CGL", "liability").fit == 0
    other_line = check_scope(motor_only, "Para 3.2", "SYN-CGL", "liability")
    assert other_line.flags == ("possible_scope: Para 3.2 applies to motor insurance policies; SYN-CGL is liability",)
    assert check_scope(motor_only, "Para 3.2", "SYN-CVP", "motor_commercial").fit == 1
    life_only = "Benefit Illustration for Life insurance products Such benefit illustration shall form part of it."
    assert check_scope(life_only, "Para 4.2", "SYN-HLT", "health_indemnity").flags == (
        "possible_scope: Para 4.2 applies to Life insurance policies; SYN-HLT is health_indemnity",)
    assert check_scope(life_only, "Para 4.2", "SYN-LIFE", "life_term").fit == 1


def test_lines_and_flag_length():
    assert line_of("motor_commercial") == "motor"
    assert line_of("employees_compensation") == "employees_compensation"
    assert line_of("crop") is None
    long = check_scope("other than a motor insurance policy", "S" * 300, "SYN-CVP", "motor_commercial").flags[0]
    assert len(long) == MAX_FLAG_LENGTH and long.endswith("…")
