"""SYNTHETIC learning demo: a larger fictitious world with KNOWN ANSWERS, for the AI service's offline simulation
(regbridge-ai simulate). Never loaded into any database. Written by generate_synthetic.py --learning-demo.

Every requirement is a regulatory duty (formal wording); every product implements most duties in its own artifacts
(operational wording, paraphrased). For each requirement x artifact the answer is one of:
  correct        the artifact addresses the duty and complies (a figure equal or stricter)
  conflict       it addresses the duty but a figure is laxer (e.g. 21 days where 15 are allowed) -> must be rejected
  not_applicable the duty doesn't apply to the product's line (scope), see notApplicable
  distractor     anything else (same-topic clauses for another duty are the hard ones)
Templated text is easier than real IRDAI text: results show that the learning loop works, not real-world accuracy.

hard=True (the default since 2026-10-17; changes written in the notes before any run) adds: D1 word-overlap decoys,
D2 vocabulary paraphrases, D3 artifact-type traps, D4 a conflict share of 0.30. hard=False reproduces the first,
easy world exactly (its random draws are unchanged; the hard changes use their own random generator).
"""
import datetime as dt
import random
import re
import uuid

NS = uuid.UUID("0d6c2a51-7f3e-4b8a-9a1c-4c5e6f708192")
MARK = "[SYNTHETIC LEARNING DEMO] "
WORDS = {1: "one", 2: "two", 3: "three", 5: "five", 7: "seven", 10: "ten", 14: "fourteen", 15: "fifteen",
         21: "twenty-one", 24: "twenty-four", 30: "thirty", 36: "thirty-six", 45: "forty-five", 48: "forty-eight",
         60: "sixty", 72: "seventy-two", 90: "ninety"}

PRODUCTS = [  # code, name, line of business
    ("DEMO-MPC", "Private Car Package Policy (demo)", "motor_private"),
    ("DEMO-MCV", "Commercial Vehicle Package Policy (demo)", "motor_commercial"),
    ("DEMO-HLT", "Individual Health Indemnity Policy (demo)", "health_indemnity"),
    ("DEMO-FIR", "Fire and Special Perils Policy (demo)", "fire"),
    ("DEMO-MAR", "Marine Cargo Open Policy (demo)", "marine_cargo"),
    ("DEMO-CGL", "Commercial General Liability Policy (demo)", "liability"),
    ("DEMO-ECP", "Employees' Compensation Policy (demo)", "employees_compensation"),
    ("DEMO-TRV", "Overseas Travel Policy (demo)", "travel"),
]
LINE = {"motor_private": "motor", "motor_commercial": "motor", "health_indemnity": "health", "fire": "fire",
        "marine_cargo": "marine", "liability": "liability", "employees_compensation": "employees_compensation",
        "travel": "travel"}

# Duties: key, topic, scope, figure (value, unit) or None, requirement wordings (first = current; a second one is an
# earlier wording with figure "old"), artifact paraphrases. {n} = figure in words (requirement) or digits (artifact).
# scope: None = every line; ("only", line); ("except", line). The scope phrase is part of the requirement wording.
DUTIES = [
    # ---- grievance redressal (guideline) ----
    ("griev_ack", "grievance", None, (3, "days"),
     ["The insurer shall acknowledge every grievance within {n} days of its receipt, stating the name of the officer "
      "dealing with it.", "The insurer shall acknowledge each complaint within {n} days of receipt."],
     ["Acknowledge every complaint within {n} days, naming the officer handling it.",
      "Each grievance received is acknowledged within {n} days with the handling officer's name.",
      "Complaints are acknowledged in writing within {n} days of receipt."]),
    ("griev_resolve", "grievance", None, (14, "days"),
     ["The insurer shall resolve every grievance within {n} days of its receipt.",
      "The insurer shall dispose of every grievance within {n} days."],
     ["Resolve every complaint within {n} days of receipt.",
      "Grievances are to be resolved and closed within {n} days.",
      "A final reply resolving the complaint is sent within {n} days of receipt."]),
    ("griev_reasons", "grievance", None, None,
     ["Where a grievance is rejected, the insurer shall inform the complainant of the reasons and of the further "
      "escalation available, including the Insurance Ombudsman."],
     ["If a complaint is rejected, give the reasons and explain how to escalate it to the Insurance Ombudsman.",
      "Rejection letters state the reasons and the escalation route to the Ombudsman."]),
    ("griev_officer", "grievance", None, None,
     ["The insurer shall publish on its website the contact details of its grievance redressal officer."],
     ["The website shows the name, email and phone number of the grievance redressal officer.",
      "Contact details of the grievance officer are published on the company website."]),
    ("griev_records", "grievance", None, None,
     ["The insurer shall maintain a register of all grievances with the date of receipt and the date of resolution."],
     ["A complaints register records each grievance with the date received and the date resolved.",
      "Every complaint is logged in the grievance register with receipt and closure dates."]),
    # ---- free-look (wording) ----
    ("fl_period", "free_look", ("except", "motor"), (15, "days"),
     ["Every policyholder of a policy with a term of one year or more, other than a motor insurance policy, shall "
      "have a free-look period of {n} days from the receipt of the policy document.",
      "Every policyholder, other than of a motor insurance policy, shall have a free-look period of {n} days."],
     ["You may return this policy within {n} days of receiving it (free-look period) if you do not agree with its terms.",
      "Free-look: the policy can be cancelled within {n} days of receipt of the policy document.",
      "A free look period of {n} days applies from the date you receive the policy."]),
    ("fl_refund", "free_look", ("except", "motor"), (7, "days"),
     ["On return of a policy during the free-look period, other than a motor insurance policy, the insurer shall "
      "refund the premium within {n} days."],
     ["Premium returned under the free-look clause is refunded within {n} days.",
      "If you return the policy in the free-look period we refund the premium within {n} days."]),
    ("fl_deduction", "free_look", ("except", "motor"), None,
     ["On a free-look refund the insurer may deduct only the proportionate risk premium and the stamp duty."],
     ["On a free-look return only stamp duty and the premium for the days on cover are deducted.",
      "Free-look refunds deduct proportionate risk premium and stamp duty only."]),
    ("fl_disclose", "free_look", ("except", "motor"), None,
     ["The policy document shall state the free-look period prominently on its first page."],
     ["The first page of the policy prominently shows the free-look period.",
      "Free-look period printed in bold on page one of the policy."]),
    ("fl_ack", "free_look", ("except", "motor"), None,
     ["The insurer shall acknowledge a free-look cancellation request in writing."],
     ["Free-look cancellation requests are confirmed to the policyholder in writing.",
      "We send a written acknowledgement for every free-look cancellation."]),
    # ---- survey (guideline) ----
    ("sv_appoint", "survey", None, (72, "hours"),
     ["Where a survey is required, the insurer shall appoint a surveyor within {n} hours of the intimation of the claim.",
      "The insurer shall appoint a surveyor within {n} hours of claim intimation."],
     ["Appoint a surveyor within {n} hours of claim intimation where a survey is needed.",
      "Surveyors are appointed within {n} hours of the claim being reported.",
      "A licensed surveyor is assigned within {n} hours of intimation."]),
    ("sv_report", "survey", None, (15, "days"),
     ["The surveyor shall submit the survey report within {n} days of appointment.",
      "The survey report shall be submitted within {n} days."],
     ["The surveyor submits the report within {n} days of appointment.",
      "Survey reports are due within {n} days of the surveyor's appointment."]),
    ("sv_interim", "survey", None, None,
     ["Where the survey cannot be completed, the surveyor shall submit an interim report stating the reasons."],
     ["If the survey is delayed the surveyor sends an interim report explaining why.",
      "An interim survey report with reasons is required when the final report is delayed."]),
    ("sv_fee", "survey", None, None,
     ["The insurer shall bear the surveyor's fees and shall not recover them from the claimant."],
     ["Surveyor fees are paid by the company and never charged to the claimant.",
      "The claimant is not charged for the surveyor's fees."]),
    ("sv_docs", "survey", None, None,
     ["The insurer shall list all documents required for the claim at the time of intimation."],
     ["At claim intimation the claimant receives the full list of documents needed.",
      "The required claim documents are listed when the claim is first reported."]),
    # ---- settlement (guideline) ----
    ("st_settle", "settlement", None, (30, "days"),
     ["The insurer shall settle or reject a claim within {n} days of receipt of the last necessary document.",
      "The insurer shall settle or reject a claim within {n} days of the survey report."],
     ["Settle or reject the claim within {n} days of the last document.",
      "Claims are settled or rejected within {n} days after the final document is received.",
      "A settlement decision is made within {n} days of receiving all documents."]),
    ("st_interest", "settlement", None, (2, "percent"),
     ["Where payment is delayed, the insurer shall pay interest at {n} per cent above the bank rate."],
     ["Delayed claim payments carry interest at bank rate plus {n}%.",
      "Interest of {n}% over the bank rate is paid on late settlements."]),
    ("st_reasons", "settlement", None, None,
     ["A rejection of a claim shall be communicated in writing with the specific reasons."],
     ["Claim rejections are sent in writing with the specific reasons.",
      "Every repudiated claim gets a written letter stating the reasons."]),
    ("st_partial", "settlement", None, None,
     ["Where the claim is partly admissible, the insurer shall pay the undisputed amount without waiting for the rest."],
     ["The undisputed part of a claim is paid without waiting for the disputed part.",
      "Pay the admitted amount first; the disputed balance is handled separately."]),
    ("st_mode", "settlement", None, None,
     ["Claim payments shall be made by electronic transfer to the account of the claimant."],
     ["Claims are paid by electronic transfer into the claimant's bank account.",
      "Settlement amounts are credited electronically to the claimant's account."]),
    # ---- cancellation (wording + rate) ----
    ("cn_scale", "cancellation", None, None,
     ["Where the policyholder cancels, the insurer shall refund the premium on the short-period scale stated in the "
      "policy."],
     ["On cancellation by the insured the premium is refunded according to the short-period scale.",
      "Short-period scale: share of annual premium retained when the insured cancels the policy."]),
    ("cn_notice", "cancellation", None, (15, "days"),
     ["The insurer may cancel a policy only for fraud, after giving at least {n} days' notice in writing."],
     ["The company may cancel only for fraud, giving at least {n} days written notice.",
      "Cancellation by the insurer requires at least {n} days notice in writing and proof of fraud."]),
    ("cn_prorata", "cancellation", None, None,
     ["Where the insurer cancels, it shall refund the premium for the unexpired period on a pro-rata basis."],
     ["If we cancel the policy, premium for the unexpired period is refunded pro rata.",
      "Insurer-initiated cancellation: pro-rata refund of the unexpired premium."]),
    ("cn_refund", "cancellation", None, (7, "days"),
     ["Any refund on cancellation shall be paid within {n} days of the cancellation."],
     ["Refunds on cancellation are paid within {n} days.",
      "Cancellation refunds are made within {n} days of the policy being cancelled."]),
    ("cn_statement", "cancellation", None, None,
     ["The insurer shall give the policyholder a statement showing how the cancellation refund was calculated."],
     ["A refund statement showing the calculation is sent with every cancellation refund.",
      "The policyholder receives a calculation sheet for the cancellation refund."]),
    # ---- disclosure (schedule + CIS) ----
    ("ds_sections", "disclosure", None, None,
     ["The policy schedule shall state the premium separately for each section of cover."],
     ["The schedule shows the premium for each section of cover separately.",
      "Premium is itemised by section of cover in the schedule."]),
    ("ds_tax", "disclosure", None, None,
     ["The policy schedule shall show separately the goods and services tax and the stamp duty."],
     ["GST and stamp duty are shown separately in the schedule.",
      "The schedule itemises goods and services tax and stamp duty."]),
    ("ds_cis", "disclosure", None, None,
     ["The insurer shall provide a Customer Information Sheet in simple language with every policy."],
     ["A Customer Information Sheet in plain language accompanies every policy.",
      "Every policy is issued with a simple-language Customer Information Sheet."]),
    ("ds_exclusions", "disclosure", None, None,
     ["The Customer Information Sheet shall set out the major exclusions of the policy."],
     ["The Customer Information Sheet lists the main exclusions.",
      "Major exclusions are summarised in the Customer Information Sheet."]),
    ("ds_sum", "disclosure", None, None,
     ["The policy schedule shall state the sum insured or limit of indemnity for each section."],
     ["The schedule states the sum insured or limit of indemnity of each section.",
      "Sum insured and limits of indemnity are shown per section in the schedule."]),
    # ---- renewal (wording) ----
    ("rn_notice", "renewal", None, (30, "days"),
     ["The insurer shall send a renewal notice at least {n} days before the expiry of the policy."],
     ["A renewal notice is sent at least {n} days before the policy expires.",
      "Renewal reminders go out no less than {n} days before expiry."]),
    ("rn_grace", "renewal", ("only", "health"), (30, "days"),
     ["Every insurer issuing a health insurance policy shall allow a grace period of {n} days for renewal."],
     ["A grace period of {n} days is allowed for paying the renewal premium.",
      "Renewal premium may be paid within a grace period of {n} days."]),
    ("rn_premium", "renewal", None, None,
     ["The renewal notice shall state any change in premium and the reasons for it."],
     ["Renewal notices show any premium change with the reasons.",
      "Any change in renewal premium is explained in the renewal notice."]),
    ("rn_bonus", "renewal", None, None,
     ["The renewal notice shall state the no claim bonus earned."],
     ["The no claim bonus earned is shown on the renewal notice.",
      "Renewal notices state the accumulated no claim bonus."]),
    ("rn_port", "renewal", ("only", "health"), (45, "days"),
     ["Every insurer issuing a health insurance policy shall accept a portability request made at least {n} days "
      "before renewal."],
     ["Portability requests are accepted if made at least {n} days before renewal.",
      "Customers may port the policy by applying at least {n} days before the renewal date."]),
    # ---- motor (wording + schedule + rules) ----
    ("mt_certificate", "motor", ("only", "motor"), None,
     ["Every insurer issuing a motor insurance policy shall issue a certificate of insurance in the specified form."],
     ["The certificate of insurance is issued in the specified form with every policy.",
      "A certificate of insurance in the prescribed form forms part of the policy."]),
    ("mt_tp", "motor", ("only", "motor"), None,
     ["In respect of motor insurance policies, third-party liability cover required by law shall not be excluded."],
     ["Third-party liability cover required by the Motor Vehicles Act cannot be removed.",
      "Section II third-party cover is compulsory and is never excluded."]),
    ("mt_pa", "motor", ("only", "motor"), (15, "lakh"),
     ["Every insurer issuing a motor insurance policy shall provide personal accident cover of at least Rs. {n} lakh "
      "for the owner-driver."],
     ["Compulsory personal accident cover of Rs. {n} lakh for the owner-driver.",
      "The owner-driver is covered for personal accident up to Rs. {n} lakh."]),
    ("mt_idv", "motor", ("only", "motor"), None,
     ["In respect of motor insurance policies, the insurer shall disclose how the insured declared value is fixed."],
     ["The insured declared value is fixed from the listed price less depreciation, as explained here.",
      "How the IDV is determined is explained in the policy."]),
    ("mt_ncb", "motor", ("only", "motor"), None,
     ["In respect of motor insurance policies, the no claim bonus shall be transferable to a new vehicle."],
     ["No claim bonus can be transferred to a replacement vehicle.",
      "The NCB earned moves with the owner to the next vehicle."]),
    # ---- health (wording + guideline) ----
    ("hl_ped", "health", ("only", "health"), (36, "months"),
     ["Every insurer issuing a health insurance policy shall not apply a waiting period for pre-existing diseases "
      "longer than {n} months."],
     ["Pre-existing diseases are covered after a waiting period of {n} months.",
      "Waiting period for pre-existing conditions: {n} months."]),
    ("hl_cashless", "health", ("only", "health"), (1, "hours"),
     ["Every insurer issuing a health insurance policy shall decide on a cashless request within {n} hour."],
     ["Cashless authorisation is decided within {n} hour of the request.",
      "Decide cashless requests within {n} hour of receipt."]),
    ("hl_discharge", "health", ("only", "health"), (3, "hours"),
     ["Every insurer issuing a health insurance policy shall decide on final discharge authorisation within {n} hours."],
     ["Final discharge authorisation is decided within {n} hours.",
      "Discharge approval is issued within {n} hours of the hospital's request."]),
    ("hl_checkup", "health", ("only", "health"), None,
     ["Every insurer issuing a health insurance policy shall state whether health check-ups are covered."],
     ["The policy states whether preventive health check-ups are covered.",
      "Health check-up benefit: stated in the benefits table."]),
    ("hl_room", "health", ("only", "health"), None,
     ["Every insurer issuing a health insurance policy shall disclose any room rent limit."],
     ["Any room rent limit is disclosed in the policy.",
      "Room rent caps, if any, are shown in the benefit schedule."]),
    # ---- product filing (rules) ----
    ("pf_file", "filing", None, None,
     ["No insurer shall offer a product unless it has been filed with the Authority under the use-and-file procedure."],
     ["Products are offered only after filing under the use-and-file procedure.",
      "A product may be sold only once it has been filed with the regulator."]),
    ("pf_revision", "filing", None, (15, "percent"),
     ["A revision of premium rates exceeding {n} per cent within a financial year shall require a fresh filing."],
     ["Rate revisions above {n}% in a financial year need a fresh filing.",
      "Any premium rate change of more than {n}% within the year is refiled before use."]),
    ("pf_register", "filing", None, None,
     ["Every filed product shall be recorded in the product register maintained by the insurer."],
     ["Each filed product is entered in the product register.",
      "The product register lists every product filed."]),
    ("pf_committee", "filing", None, None,
     ["Every product shall be approved by the Product Management Committee before filing."],
     ["The Product Management Committee approves each product before it is filed.",
      "Product Management Committee sign-off is required before filing."]),
    ("pf_withdraw", "filing", None, (90, "days"),
     ["The insurer shall give at least {n} days' notice to policyholders before withdrawing a product."],
     ["Policyholders get at least {n} days notice before a product is withdrawn.",
      "Withdrawal of a product is notified at least {n} days in advance."]),
    # ---- policyholder data (rules) ----
    ("pd_kyc", "policyholder", None, None,
     ["The insurer shall complete know your customer verification before issuing a policy."],
     ["KYC verification is completed before the policy is issued.",
      "Know your customer checks are done before issuance."]),
    ("pd_nominee", "policyholder", None, None,
     ["The insurer shall offer every policyholder the facility to nominate a nominee."],
     ["Every policyholder may nominate a nominee.",
      "A nomination facility is offered to all policyholders."]),
    ("pd_change", "policyholder", None, (7, "days"),
     ["A change of nominee shall be recorded within {n} days of the request."],
     ["Changes of nominee are recorded within {n} days.",
      "Nominee changes are registered within {n} days of the request."]),
    ("pd_consent", "policyholder", None, None,
     ["The insurer shall obtain the policyholder's consent before sharing personal data with third parties."],
     ["Personal data is shared with third parties only with the policyholder's consent.",
      "Consent is obtained before any personal data is passed to third parties."]),
    ("pd_copy", "policyholder", None, (10, "days"),
     ["The insurer shall provide a copy of the proposal form to the policyholder within {n} days of issuing the policy."],
     ["A copy of the proposal form is sent within {n} days of issuance.",
      "The policyholder receives the proposal form copy within {n} days after the policy is issued."]),
    # ---- line-specific operations (guideline) ----
    ("ls_travel", "line_specific", ("only", "travel"), None,
     ["Every insurer issuing a travel insurance policy shall run an emergency assistance helpline round the clock."],
     ["The emergency assistance helpline is staffed round the clock.",
      "A helpline available day and night assists insured travellers."]),
    ("ls_marine", "line_specific", ("only", "marine"), (7, "days"),
     ["Every insurer issuing a marine insurance policy shall arrange a cargo survey within {n} days of intimation."],
     ["A cargo survey is arranged within {n} days of intimation.",
      "Cargo losses are surveyed within {n} days of being reported."]),
    ("ls_fire", "line_specific", ("only", "fire"), None,
     ["Every insurer issuing a fire insurance policy shall carry out a risk inspection before accepting large risks."],
     ["Large fire risks are inspected before acceptance.",
      "A risk inspection precedes acceptance of large fire risks."]),
    ("ls_liability", "line_specific", ("only", "liability"), None,
     ["Every insurer issuing a liability insurance policy shall state the any-one-accident and any-one-year limits."],
     ["The schedule states the any-one-accident and any-one-year limits.",
      "AOA and AOY limits are shown in the schedule."]),
    ("ls_ec", "line_specific", ("only", "employees_compensation"), None,
     ["Every insurer issuing an employees' compensation insurance policy shall indemnify the liability under the "
      "Employees' Compensation Act."],
     ["Indemnifies the employer's liability under the Employees' Compensation Act.",
      "Covers compensation payable under the Employees' Compensation Act."]),
]
TOPIC_ARTIFACT = {  # topic -> (artifact type, form kind or None, title)
    "grievance": ("guideline", None, "Grievance Redressal Procedure"),
    "free_look": ("form", "wording", "Policy Wording - Free-look Conditions"),
    "survey": ("guideline", None, "Claims Survey Guideline"),
    "settlement": ("guideline", None, "Claims Settlement Guideline"),
    "cancellation": ("form", "wording", "Policy Wording - Cancellation Conditions"),
    "disclosure": ("form", "schedule", "Policy Schedule and Customer Information Sheet"),
    "renewal": ("form", "wording", "Policy Wording - Renewal Conditions"),
    "motor": ("form", "wording", "Motor Policy Wording"),
    "health": ("form", "wording", "Health Policy Wording - Benefits and Waiting Periods"),
    "filing": ("rule", None, "Product Governance Rules"),
    "policyholder": ("rule", None, "Policyholder Servicing Rules"),
    "line_specific": ("guideline", None, "Line-specific Operations Guideline"),
}
DISTRACTORS = [  # generic artifacts every product has (never the answer to anything)
    ("rate", None, "Base Premium Rates", "Base premium rates by risk class, per mille of the sum insured."),
    ("rate", None, "Loadings and Discounts", "Loadings for adverse claims experience and discounts for safety measures."),
    ("rule", None, "Underwriting Referral Limits", "Risks above the authority limit are referred to the underwriter."),
    ("form", "endorsement", "Additional Insured Endorsement", "Adds a named party as an additional insured."),
    ("form", "proposal", "Proposal Form", "Proposal form collecting the proposer's details and risk information."),
]
# Duties whose figure is a minimum ("at least 30 days' notice", a 15-day free-look period, 2% interest, Rs. 15 lakh
# cover): there an artifact is laxer with a SMALLER figure. Every other figure is a maximum (a deadline, a waiting
# period, a revision limit): laxer = larger.
MINIMUM = {"fl_period", "rn_notice", "rn_grace", "cn_notice", "pf_withdraw", "mt_pa", "st_interest"}
CONFLICT_SHARE = 0.15       # of implemented duties with a figure: the artifact's figure is laxer
HARD_CONFLICT_SHARE = 0.30  # D4
PARAPHRASE_SHARE = 0.5      # D2: share of artifact clauses rewritten with other vocabulary

# D1: per topic, a decoy that reuses the topic's words for a different, harmless obligation (always a distractor)
DECOYS = {
    "grievance": "Complaint statistics, including the number of grievances received and resolved, are reported to "
                 "the board every quarter.",
    "free_look": "Free-look cancellations are analysed every month to improve the clarity of the policy document.",
    "survey": "Surveyors are empanelled after checking their licence and are rated on the quality of their survey "
              "reports.",
    "settlement": "Claim settlement ratios are published in the annual report with the number of claims settled.",
    "cancellation": "Reasons for cancellation are recorded to monitor how many policies are cancelled before expiry.",
    "disclosure": "Brochures use the same product name as the policy schedule and the Customer Information Sheet.",
    "renewal": "Renewal rates are tracked by distribution channel and reported to the sales team.",
    "motor": "Third-party injury claims under motor policies are reviewed by the legal team for litigation strategy.",
    "health": "Network hospitals are reviewed every year for their tariff agreements on cashless treatment.",
    "filing": "The product team keeps a calendar of planned filing dates for new products.",
    "policyholder": "Policyholder data is backed up every day to a secure data centre.",
    "line_specific": "Large-loss reports for each line of business are sent to the reinsurers.",
}
# D2: other vocabulary for the same meaning (whole words; longest first)
PARAPHRASES = {
    "Acknowledge": "Confirm receipt of", "acknowledge": "confirm receipt of", "acknowledged": "confirmed as received",
    "Resolve": "Close", "resolve": "close", "resolved": "closed",
    "Complaints": "Dissatisfaction cases", "complaints": "dissatisfaction cases", "complaint": "dissatisfaction case",
    "grievances": "dissatisfaction cases", "grievance": "dissatisfaction case",
    "Surveyors": "Loss assessors", "surveyors": "loss assessors", "surveyor": "loss assessor", "survey": "assessment",
    "refunded": "repaid", "refund": "repayment", "Refunds": "Repayments", "refunds": "repayments",
    "premium": "price of cover", "policyholder": "customer", "Policyholders": "Customers",
    "cancellation": "termination", "cancelled": "terminated", "cancel": "terminate",
    "Settle": "Pay out", "settled": "paid out", "settle": "pay out",
    "renewal": "continuation", "nominee": "beneficiary", "schedule": "cover summary",
    "exclusions": "things not covered", "interest": "late-payment compensation",
}
PARAPHRASE_WORD = re.compile(r"\b(" + "|".join(sorted(map(re.escape, PARAPHRASES), key=len, reverse=True)) + r")\b")
# D3: per product, rate tables and rules that echo requirement topics without implementing any duty (distractors)
TRAPS = [
    ("rate", None, "Grievance Handling Cost Loading",
     "Loading of 2% on the premium for grievance handling and complaint resolution costs."),
    ("rule", None, "Free-look Cancellation Statistics",
     "Free-look cancellations above 5% of policies sold are reported to the product committee within 30 days."),
    ("rate", None, "Claim Settlement Expense Ratio",
     "Expense ratio for claim settlement and surveyor fees, used in pricing."),
    ("rule", None, "Renewal Discount Eligibility",
     "A renewal discount of 5% applies when no claim was made in the expiring policy."),
    ("rate", None, "Cancellation Refund Reserve",
     "Reserve factor for premium refunds on cancellation, per mille of written premium."),
]
IMPLEMENT_SHARE = 0.75      # duties a product implements (the rest are gaps: no correct artifact)
# multi=True (the gold world, 2026-10-31, for ranking metrics: precision@3 and recall@5 need cells with several right
# artifacts): its own random generator, so the other worlds stay exactly as they were
MULTI_SHARE = 0.4           # D5: implemented duties a product's Customer Information Sheet restates (a 2nd right answer)
NEAR_SHARE = 0.3            # D6: duties with a near-copy elsewhere: a laxer figure (conflict) or another line (distractor)
OLD_WORDINGS = 8            # families with an earlier, superseded wording


def uid(*parts) -> str:
    return str(uuid.uuid5(NS, "/".join(str(p) for p in parts)))


def applies(scope, line: str) -> bool:
    if scope is None:
        return True
    kind, target = scope
    return (LINE[line] == target) if kind == "only" else (LINE[line] != target)


def figure_text(value, unit, words: bool) -> str:
    """Requirements write small figures in words (as regulations do); artifacts and rupee amounts use digits."""
    return WORDS.get(value, str(value)) if words and unit != "lakh" else str(value)


def laxer(value, unit, minimum: bool, rng):
    """A conflicting figure: less than a minimum, more than a maximum."""
    if minimum:
        step = {"lakh": rng.choice([5, 10]), "percent": 1}.get(unit, rng.choice([1, 5, 7]))
        return max(1, value - step)   # every minimum in DUTIES is above 1, so this is always smaller
    if unit == "hours":
        return value * rng.choice([2, 3])
    if unit == "percent":
        return value + rng.choice([1, 5])
    return value + rng.choice([1, 7, 15])


def stricter(value, unit, minimum: bool, rng):
    """A compliant figure: usually the same, sometimes stricter (more than a minimum, less than a maximum)."""
    if rng.random() >= 0.3:
        return value
    if minimum:
        return value + (5 if unit == "lakh" else 1)
    return value - 1 if value > 2 else value


def paraphrase(text: str) -> str:
    """D2: the same clause in other words (whole-word replacements)."""
    return PARAPHRASE_WORD.sub(lambda m: PARAPHRASES[m.group(1)], text)


def build(seed: int = 7, hard: bool = True, multi: bool = False) -> dict:
    rng = random.Random(seed)
    hard_rng = random.Random(seed + 1000)   # only the hard changes draw from it: the easy world stays identical
    multi_rng = random.Random(seed + 2000)  # only D5 / D6 draw from it: the hard world stays identical
    conflict_share = HARD_CONFLICT_SHARE if hard else CONFLICT_SHARE
    regulation_id = uid("regulation", "DEMO/REG/2026/01")
    requirements, answers, not_applicable = [], [], []
    old_keys = set(rng.sample([d[0] for d in DUTIES if d[3]], OLD_WORDINGS))
    req_id = {}
    for i, (key, topic, scope, figure, req_texts, _) in enumerate(DUTIES):
        section = f"Regulation {i // 5 + 1}({i % 5 + 1})"
        family = uid("requirement", key)
        req_id[key] = family
        current_text = req_texts[0].format(n=figure_text(*figure, words=True) if figure else "")
        if key in old_keys:
            old_value = figure[0] + (1 if figure[1] != "lakh" else -5)
            old_text = (req_texts[1] if len(req_texts) > 1 else req_texts[0]).format(n=figure_text(old_value, figure[1], True))
            requirements.append({"id": family, "familyId": family, "regulationId": regulation_id,
                                 "regulationCitation": "DEMO/REG/2026/01", "section": section,
                                 "verbatimText": MARK + old_text, "current": False, "synthetic": True})
            req_id[key] = uid("requirement", key, "v2")
        requirements.append({"id": req_id[key], "familyId": family, "regulationId": regulation_id,
                             "regulationCitation": "DEMO/REG/2026/01", "section": section,
                             "verbatimText": MARK + current_text, "current": True, "synthetic": True})

    products, artifacts = [], []
    for code, name, line in PRODUCTS:
        pid = uid("product", code)
        products.append({"id": pid, "code": code, "name": name, "lineOfBusiness": line, "jurisdiction": "IN",
                         "synthetic": True})
        by_topic: dict[str, list[tuple[str, str, str]]] = {}
        implemented = []    # (key, label, template, value, figure, art_texts) for D5 / D6; draws nothing from rng
        for key, topic, scope, figure, _, art_texts in DUTIES:
            if not applies(scope, line):
                not_applicable.append({"requirementId": req_id[key], "productId": pid})
                continue
            if rng.random() > IMPLEMENT_SHARE:
                continue    # a gap: nothing in this product addresses the duty
            label, text = "correct", rng.choice(art_texts)
            template, value = text, None
            if figure:
                minimum = key in MINIMUM
                value = stricter(figure[0], figure[1], minimum, rng)
                if rng.random() < conflict_share:
                    value, label = laxer(figure[0], figure[1], minimum, rng), "conflict"
                text = text.format(n=figure_text(value, figure[1], words=False))
            implemented.append((key, label, template, value, figure, art_texts))
            if hard and hard_rng.random() < PARAPHRASE_SHARE:
                text = paraphrase(text)
            by_topic.setdefault(topic, []).append((key, label, text))
        number = 0
        for topic, clauses in by_topic.items():
            rng.shuffle(clauses)
            parts = [clauses] if len(clauses) <= 3 else [clauses[:len(clauses) // 2], clauses[len(clauses) // 2:]]
            for part_no, part in enumerate(parts, 1):
                number += 1
                typ, form_kind, title = TOPIC_ARTIFACT[topic]
                acode = f"{code[5:]}-{topic[:3].upper()}{part_no}"
                aid = uid("artifact", code, acode)
                artifacts.append(_artifact(aid, pid, code, typ, form_kind, acode, f"{title} ({code})",
                                           " ".join(t for _, _, t in part)))
                answers += [{"requirementId": req_id[k], "artifactId": aid, "label": lab} for k, lab, _ in part]
        for j, (typ, form_kind, title, text) in enumerate(DISTRACTORS, 1):
            acode = f"{code[5:]}-GEN{j}"
            artifacts.append(_artifact(uid("artifact", code, acode), pid, code, typ, form_kind, acode, title, text))
        if hard:
            for topic in TOPIC_ARTIFACT:
                typ, form_kind, title = TOPIC_ARTIFACT[topic]
                acode = f"{code[5:]}-{topic[:3].upper()}D"
                artifacts.append(_artifact(uid("artifact", code, acode), pid, code, typ, form_kind, acode,
                                           f"{title} - Monitoring ({code})", DECOYS[topic]))
            for j, (typ, form_kind, title, text) in enumerate(TRAPS, 1):
                acode = f"{code[5:]}-TRP{j}"
                artifacts.append(_artifact(uid("artifact", code, acode), pid, code, typ, form_kind, acode, title, text))
        if multi:
            artifacts_added, more_answers = _multi(code, pid, line, implemented, multi_rng)
            artifacts += artifacts_added
            answers += [{"requirementId": req_id[k], "artifactId": aid, "label": lab} for k, aid, lab in more_answers]
    extra = {"multi": True} if multi else {}
    return {
        "comment": "SYNTHETIC learning demo - fictitious; generated by generate_synthetic.py --learning-demo; "
                   "never edit by hand; never load into a database",
        "synthetic": True,
        "purpose": "Known answers for the AI service's offline learning simulation (regbridge-ai simulate). Templated "
                   "text is easier than real regulation: results show that learning works, not real-world accuracy.",
        "seed": seed,
        "hard": hard,
        "products": products, "requirements": requirements, "artifacts": artifacts,
        "answers": answers, "notApplicable": not_applicable, **extra,
    }


def _multi(code: str, pid: str, line: str, implemented: list, rng: random.Random) -> tuple[list[dict], list[tuple]]:
    """D5 and D6 for one product: its Customer Information Sheet restates some implemented duties in the other
    wording (a second correct artifact for that duty); its branch practice notes hold near-copies of right clauses,
    with a laxer figure (conflict: addresses the duty but must be rejected) or, for duties without a figure, limited to
    another line of business (distractor: not this product's practice)."""
    cis, near = [], []
    for key, label, template, value, figure, art_texts in implemented:
        if label == "correct" and rng.random() < MULTI_SHARE:
            text = rng.choice([t for t in art_texts if t != template] or art_texts)
            cis.append((key, "correct", text.format(n=figure_text(value, figure[1], False)) if figure else text))
        if rng.random() < NEAR_SHARE:
            if figure:
                lax = laxer(figure[0], figure[1], key in MINIMUM, rng)
                near.append((key, "conflict", template.format(n=figure_text(lax, figure[1], False))))
            else:
                other = rng.choice(sorted(set(LINE.values()) - {LINE[line]})).replace("_", " ")
                near.append((key, None, f"For {other} policies only: {template}"))
    artifacts, answers = [], []
    for part, typ, form_kind, title, clauses in (("CIS", "form", "schedule", "Customer Information Sheet - Key Terms",
                                                  cis),
                                                 ("PRC", "guideline", None, "Branch Practice Notes", near)):
        if clauses:
            acode = f"{code[5:]}-{part}"
            aid = uid("artifact", code, acode)
            artifacts.append(_artifact(aid, pid, code, typ, form_kind, acode, f"{title} ({code})",
                                       " ".join(t for _, _, t in clauses)))
            answers += [(key, aid, lab) for key, lab, _ in clauses if lab]
    return artifacts, answers


def _artifact(aid, pid, pcode, typ, form_kind, code, title, text) -> dict:
    attributes = {"form_kind": form_kind} if typ == "form" else {}
    return {"id": aid, "productId": pid, "productCode": pcode, "type": typ, "code": code, "version": 1,
            "title": title, "effectiveDate": dt.date(2025, 4, 1).isoformat(), "expirationDate": None,
            "synthetic": True, "body": MARK + text, "attributes": attributes}
