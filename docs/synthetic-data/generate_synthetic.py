#!/usr/bin/env python3
"""
RegBridge synthetic test universe generator.

Creates 3 commercial P&C products (Commercial Auto, Workers Comp, General
Liability), each with forms, underwriting rules and rate tables, plus
in-force policies whose premiums are actually calculated from those rate
tables. Output is a single SQL file.

EVERYTHING IS FICTITIOUS: form numbers, class codes, rates, insured names.
Do not use the numbers for real pricing.

Usage:
    python generate_synthetic.py                       # 300 policies, seed 42
    python generate_synthetic.py --policies 500 --seed 7 --as-of 2026-09-25 \
        --out seed-data.sql

Same seed + same arguments => byte-identical output (stable UUIDs), so the
file is safe to regenerate and commit.
"""
import argparse
import datetime as dt
import json
import random
import uuid

NS = uuid.UUID("5b0a7c1e-3d2f-4e6a-9c1b-7a8e2f4d6b10")
V1_START = dt.date(2024, 1, 1)      # first edition of every synthetic artifact
REVISION = dt.date(2026, 4, 1)      # date some forms / rate tables were revised
STATES = ["TX", "CA", "FL", "IL", "NY", "GA"]
STATE_FACTOR = {"TX": 1.00, "CA": 1.22, "FL": 1.15, "IL": 1.05, "NY": 1.30, "GA": 0.97}
SEED_USER_EMAIL = "seed-bot@regbridge.local"


def uid(*parts):
    return str(uuid.uuid5(NS, "/".join(str(p) for p in parts)))


def q(v):
    """SQL literal."""
    if v is None:
        return "NULL"
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, int):
        return str(v)
    if isinstance(v, float):
        return f"{v:.2f}"
    if isinstance(v, dt.date):
        return f"'{v.isoformat()}'"
    if isinstance(v, (dict, list)):
        return "'" + json.dumps(v, separators=(",", ":"), ensure_ascii=False).replace("'", "''") + "'::jsonb"
    return "'" + str(v).replace("'", "''") + "'"


def r2(x):
    return round(x + 1e-9, 2)


def versions(versioned):
    if versioned:
        return [("1", V1_START, REVISION), ("2", REVISION, None)]
    return [("1", V1_START, None)]


def add_year(d):
    try:
        return d.replace(year=d.year + 1)
    except ValueError:  # Feb 29
        return d.replace(year=d.year + 1, day=28)


# =====================================================================
# Rate-table builders: fn(version) -> {"unit":..., "rows":[...]}
# Version 2 of a revised table applies a filed rate change.
# =====================================================================
CA_CLASSES = {
    "PPT": ("Private passenger type", 850),
    "VAN": ("Van / cargo van", 1100),
    "LT":  ("Light truck up to 10,000 lb GVW", 1200),
    "MT":  ("Medium truck 10,001-20,000 lb GVW", 1900),
    "HT":  ("Heavy truck 20,001-45,000 lb GVW", 2800),
    "XHT": ("Extra-heavy truck over 45,000 lb GVW", 3900),
}
CA_AGE_BANDS = [("0-3", 0, 3, 2.10), ("4-7", 4, 7, 1.85), ("8-12", 8, 12, 1.60), ("13-20", 13, 20, 1.40)]
CA_RADIUS = {"local_0_50": 1.00, "intermediate_51_200": 1.15, "long_201_500": 1.35}
CA_ILF = {"500000": 0.85, "1000000": 1.00, "2000000": 1.18}
CA_EXPERIENCE = {"under_3": 1.25, "3_5": 1.10, "6_10": 1.00, "over_10": 0.92}
CA_PD_DED = {"500": 1.00, "1000": 0.90, "2500": 0.78, "5000": 0.68}

WC_CLASSES = {
    "S101": ("Clerical office employees", 0.18, 58000),
    "S205": ("Retail store", 1.10, 34000),
    "S310": ("Restaurant", 1.65, 30000),
    "S412": ("Light manufacturing", 2.40, 46000),
    "S518": ("Warehouse and distribution", 3.10, 42000),
    "S620": ("Carpentry - residential", 6.80, 52000),
    "S725": ("Landscaping and lawn care", 4.20, 38000),
    "S830": ("Trucking - intrastate", 5.60, 54000),
}
WC_DISCOUNT = [(0, 10000, 0.00), (10000, 200000, 0.05), (200000, 1750000, 0.08), (1750000, None, 0.10)]
WC_EXPENSE_CONSTANT = {"TX": 180, "CA": 250, "FL": 200, "IL": 190, "NY": 240, "GA": 170}
WC_EL_LIMITS = {"100/500/100": 0.000, "500/500/500": 0.011, "1000/1000/1000": 0.016}
WC_DEDUCTIBLE = {"0": 0.00, "1000": 0.02, "2500": 0.04, "5000": 0.06}
WC_TERRORISM = {"TX": 0.01, "CA": 0.03, "FL": 0.02, "IL": 0.02, "NY": 0.03, "GA": 0.01}

GL_CLASSES = {
    "G101": ("Office building - lessor's risk only", 0.35, 0.00, 500),
    "G210": ("Retail - clothing store", 0.90, 0.25, 500),
    "G315": ("Restaurant - limited liquor", 2.10, 0.40, 750),
    "G420": ("Contractor - electrical", 4.80, 2.10, 1000),
    "G425": ("Contractor - plumbing", 5.20, 2.40, 1000),
    "G530": ("Manufacturing - wood furniture", 3.40, 3.10, 1000),
    "G640": ("Janitorial services", 3.90, 0.60, 750),
    "G750": ("Landscaping services", 4.10, 0.90, 750),
}
GL_ILF = {"500000/1000000": 0.90, "1000000/2000000": 1.00, "2000000/4000000": 1.21}
GL_DEDUCTIBLE = {"0": 0.00, "1000": 0.03, "2500": 0.06, "5000": 0.09}
GL_ENDT_CHARGE = {"GL-F03": 250, "GL-F04": 150, "GL-F05": 150}


def rt_ca_base(v):
    m = 1.04 if v == "2" else 1.0
    return {"unit": "annual liability rate per vehicle, USD, at $1M CSL",
            "rate_change_vs_prior": "+4.0%" if v == "2" else None,
            "rows": [{"vehicle_class": c, "description": d, "state": s, "rate": r2(b * STATE_FACTOR[s] * m)}
                     for c, (d, b) in CA_CLASSES.items() for s in STATES]}


def rt_ca_pd(v):
    return {"unit": "physical damage rate per $100 of stated value",
            "rows": [{"age_band": n, "min_age": lo, "max_age": hi, "rate": rate} for n, lo, hi, rate in CA_AGE_BANDS]}


def rt_simple(unit, mapping, key):
    return lambda v: {"unit": unit, "rows": [{key: k, "factor": f} for k, f in mapping.items()]}


def rt_ca_hno(v):
    return {"unit": "flat annual charge, USD, hired and non-owned auto liability",
            "rows": [{"state": s, "charge": r2(250 * STATE_FACTOR[s])} for s in STATES]}


def rt_wc_manual(v):
    m = 0.97 if v == "2" else 1.0
    return {"unit": "manual rate per $100 of payroll",
            "rate_change_vs_prior": "-3.0%" if v == "2" else None,
            "rows": [{"class_code": c, "description": d, "state": s, "rate": r2(b * STATE_FACTOR[s] * m)}
                     for c, (d, b, _) in WC_CLASSES.items() for s in STATES]}


def rt_wc_discount(v):
    return {"unit": "premium discount by standard premium layer",
            "rows": [{"from": lo, "to": hi, "discount": d} for lo, hi, d in WC_DISCOUNT]}


def rt_wc_expense(v):
    return {"unit": "expense constant per policy, USD",
            "rows": [{"state": s, "amount": a} for s, a in WC_EXPENSE_CONSTANT.items()]}


def rt_wc_terror(v):
    return {"unit": "terrorism and catastrophe charge per $100 of payroll",
            "rows": [{"state": s, "rate": r} for s, r in WC_TERRORISM.items()]}


def rt_gl_prem(v):
    m = 1.05 if v == "2" else 1.0
    return {"unit": "premises/operations rate per $1,000 of annual sales",
            "rate_change_vs_prior": "+5.0%" if v == "2" else None,
            "rows": [{"class_code": c, "description": d, "state": s, "rate": r2(p * STATE_FACTOR[s] * m)}
                     for c, (d, p, _, _) in GL_CLASSES.items() for s in STATES]}


def rt_gl_prod(v):
    return {"unit": "products/completed operations rate per $1,000 of annual sales",
            "rows": [{"class_code": c, "rate": pc} for c, (_, _, pc, _) in GL_CLASSES.items()]}


def rt_gl_min(v):
    return {"unit": "minimum premium by class, USD",
            "rows": [{"class_code": c, "minimum": mp} for c, (_, _, _, mp) in GL_CLASSES.items()]}


def rt_gl_endt(v):
    return {"unit": "flat charge per endorsement, USD",
            "rows": [{"form_code": f, "charge": c} for f, c in GL_ENDT_CHARGE.items()]}


# =====================================================================
# Product catalogue
# forms: (code, title, mandatory?, versioned?, summary)
# rules: (code, title, text, logic)
# rates: (code, title, versioned?, builder)
# =====================================================================
PRODUCTS = [
    {
        "code": "SYN-CA", "name": "Commercial Auto (synthetic)", "lob": "commercial_auto",
        "forms": [
            ("CA-F01", "Business Auto Coverage Form", True, True,
             "Covers liability for bodily injury and property damage arising from ownership, maintenance or use of covered autos, and optional physical damage to covered autos."),
            ("CA-F02", "Business Auto Declarations", True, False,
             "Names the insured, policy period, covered auto symbols, limits, deductibles and premium."),
            ("CA-F03", "Schedule of Covered Autos", True, False,
             "Lists each covered vehicle with class, model year, stated value and garaging location."),
            ("CA-F04", "Hired and Non-Owned Auto Liability Endorsement", False, False,
             "Extends liability coverage to autos the insured hires or borrows and autos owned by employees used in the business."),
            ("CA-F05", "Uninsured and Underinsured Motorists Endorsement", False, True,
             "Pays damages the insured is legally entitled to recover from an owner or driver of an uninsured or underinsured vehicle."),
            ("CA-F06", "Additional Insured - Lessor Endorsement", False, False,
             "Adds the lessor of a leased auto as an insured for liability arising from the leased auto."),
            ("CA-F07", "Waiver of Subrogation Endorsement", False, False,
             "Waives the insurer's right of recovery against a person or organization named in the schedule."),
            ("CA-F08", "Cancellation and Nonrenewal Endorsement", True, False,
             "Sets notice periods for cancellation and nonrenewal consistent with state requirements."),
        ],
        "rules": [
            ("CA-U01", "Maximum fleet size", "Risks with more than 50 power units are not eligible.",
             {"category": "eligibility", "field": "fleet_size", "op": "<=", "value": 50, "else": "decline"}),
            ("CA-U02", "Hazardous materials hauling", "Risks that transport placardable hazardous materials are not eligible.",
             {"category": "eligibility", "field": "hazmat_hauling", "op": "==", "value": False, "else": "decline"}),
            ("CA-U03", "Operating radius", "Vehicles operating beyond a 500-mile radius are not eligible.",
             {"category": "eligibility", "field": "radius_class", "op": "in", "value": list(CA_RADIUS), "else": "decline"}),
            ("CA-U04", "Years in business", "Businesses with fewer than 3 years of operation require underwriter referral.",
             {"category": "referral", "field": "years_in_business", "op": ">=", "value": 3, "else": "refer"}),
            ("CA-U05", "Vehicle age", "Vehicles older than 20 model years require referral and are not eligible for physical damage.",
             {"category": "referral", "field": "max_vehicle_age", "op": "<=", "value": 20, "else": "refer"}),
            ("CA-U06", "Prior loss ratio", "A three-year loss ratio above 70% requires underwriter referral.",
             {"category": "referral", "field": "loss_ratio_3yr", "op": "<=", "value": 0.70, "else": "refer"}),
            ("CA-U07", "Driver age for heavy units", "Drivers of medium, heavy or extra-heavy trucks must be at least 21 years old.",
             {"category": "eligibility", "field": "min_driver_age", "op": ">=", "value": 21, "applies_to_classes": ["MT", "HT", "XHT"], "else": "decline"}),
            ("CA-U08", "Driver MVR standard", "Drivers with more than one major violation in 36 months must be excluded or referred.",
             {"category": "eligibility", "field": "max_major_violations_per_driver", "op": "<=", "value": 1, "else": "refer"}),
            ("CA-U09", "Maximum liability limit", "Combined single limits above $2,000,000 require referral.",
             {"category": "limits", "field": "liability_limit", "op": "<=", "value": 2000000, "else": "refer"}),
            ("CA-U10", "Minimum physical damage deductible", "Physical damage deductibles below $500 are not offered.",
             {"category": "limits", "field": "pd_deductible", "op": ">=", "value": 500, "else": "decline"}),
            ("CA-U11", "Schedule rating range", "Schedule rating credits or debits may not exceed 25% in total.",
             {"category": "pricing", "field": "schedule_mod", "op": "between", "value": [-0.25, 0.25], "else": "refer"}),
            ("CA-U12", "Minimum premium", "The minimum annual policy premium is $1,500.",
             {"category": "pricing", "field": "written_premium", "op": "min", "value": 1500, "else": "apply_minimum"}),
            ("CA-U13", "Mandatory UM/UIM states", "Policies in NY and FL must attach the uninsured and underinsured motorists endorsement.",
             {"category": "forms", "field": "state", "op": "in", "value": ["NY", "FL"], "then": "require_form", "form_code": "CA-F05"}),
        ],
        "rates": [
            ("CA-R01", "Base Liability Rates by Vehicle Class and State", True, rt_ca_base),
            ("CA-R02", "Physical Damage Rates by Vehicle Age", False, rt_ca_pd),
            ("CA-R03", "Radius of Operation Factors", False, rt_simple("liability factor", CA_RADIUS, "radius_class")),
            ("CA-R04", "Increased Limits Factors", False, rt_simple("factor relative to $1M CSL", CA_ILF, "limit")),
            ("CA-R05", "Driver Experience Factors", False, rt_simple("liability factor", CA_EXPERIENCE, "avg_experience_band")),
            ("CA-R06", "Physical Damage Deductible Factors", False, rt_simple("physical damage factor", CA_PD_DED, "deductible")),
            ("CA-R07", "Hired and Non-Owned Auto Charges", False, rt_ca_hno),
        ],
    },
    {
        "code": "SYN-WC", "name": "Workers Compensation (synthetic)", "lob": "workers_compensation",
        "forms": [
            ("WC-F01", "Workers Compensation and Employers Liability Policy", True, True,
             "Part One pays statutory workers compensation benefits; Part Two covers employers liability for work-related injury claims."),
            ("WC-F02", "Information Page", True, False,
             "Shows the insured, covered states, employers liability limits, class codes, estimated payroll and premium."),
            ("WC-F03", "Blanket Waiver of Subrogation Endorsement", False, False,
             "Waives recovery rights against persons or organizations the insured has agreed in writing to waive."),
            ("WC-F04", "Alternate Employer Endorsement", False, False,
             "Extends coverage to a named alternate employer for employees leased or loaned to it."),
            ("WC-F05", "Voluntary Compensation Endorsement", False, False,
             "Pays benefits to designated employees not subject to the workers compensation law."),
            ("WC-F06", "Premium Due Date Endorsement", True, False,
             "Sets instalment due dates and the consequences of late premium payment."),
            ("WC-F07", "Other States Coverage Endorsement", False, True,
             "Provides coverage when employees are temporarily working in states not listed on the information page."),
        ],
        "rules": [
            ("WC-U01", "Maximum experience modification", "Risks with an experience modification above 1.50 are not eligible.",
             {"category": "eligibility", "field": "experience_mod", "op": "<=", "value": 1.50, "else": "decline"}),
            ("WC-U02", "Experience modification referral", "Experience modifications above 1.25 require underwriter referral.",
             {"category": "referral", "field": "experience_mod", "op": "<=", "value": 1.25, "else": "refer"}),
            ("WC-U03", "Ineligible class codes", "Class codes S900 through S999 (roofing, demolition, blasting) are not eligible.",
             {"category": "eligibility", "field": "class_codes", "op": "none_in_range", "value": ["S900", "S999"], "else": "decline"}),
            ("WC-U04", "Maximum employee count", "Risks with more than 500 employees require referral.",
             {"category": "referral", "field": "employee_count", "op": "<=", "value": 500, "else": "refer"}),
            ("WC-U05", "Prior coverage", "Applicants without 12 months of continuous prior coverage require referral.",
             {"category": "referral", "field": "prior_coverage_12m", "op": "==", "value": True, "else": "refer"}),
            ("WC-U06", "Maritime exposure", "Risks with longshore or maritime (USL&H) exposure are not eligible.",
             {"category": "eligibility", "field": "uslh_exposure", "op": "==", "value": False, "else": "decline"}),
            ("WC-U07", "Minimum premium", "The minimum annual policy premium is $750.",
             {"category": "pricing", "field": "written_premium", "op": "min", "value": 750, "else": "apply_minimum"}),
            ("WC-U08", "Schedule rating range", "Schedule rating may not exceed 25% credit or debit.",
             {"category": "pricing", "field": "schedule_mod", "op": "between", "value": [-0.25, 0.25], "else": "refer"}),
            ("WC-U09", "Subcontractor certificates", "Insureds using subcontractors must collect certificates of insurance or payroll is charged.",
             {"category": "underwriting", "field": "uses_subcontractors", "op": "==", "value": True, "then": "require_certificates"}),
            ("WC-U10", "Safety program", "Risks with more than 50 employees must maintain a written safety program.",
             {"category": "underwriting", "field": "employee_count", "op": ">", "value": 50, "then": "require_safety_program"}),
            ("WC-U11", "Drug-free workplace credit", "Certified drug-free workplaces in FL and GA receive a 5% credit.",
             {"category": "pricing", "field": "drug_free_certified", "op": "==", "value": True, "states": ["FL", "GA"], "then": "credit", "amount": 0.05}),
            ("WC-U12", "Out-of-state employees", "Insureds with employees working outside the covered state must attach the other states coverage endorsement.",
             {"category": "forms", "field": "out_of_state_employees", "op": "==", "value": True, "then": "require_form", "form_code": "WC-F07"}),
        ],
        "rates": [
            ("WC-R01", "Manual Rates by Class Code and State", True, rt_wc_manual),
            ("WC-R02", "Premium Discount Schedule", False, rt_wc_discount),
            ("WC-R03", "Expense Constants by State", False, rt_wc_expense),
            ("WC-R04", "Employers Liability Increased Limits", False, rt_simple("additional charge as share of manual premium", WC_EL_LIMITS, "el_limits")),
            ("WC-R05", "Small Deductible Credits", False, rt_simple("credit on manual premium", WC_DEDUCTIBLE, "deductible")),
            ("WC-R06", "Terrorism and Catastrophe Charges", False, rt_wc_terror),
        ],
    },
    {
        "code": "SYN-GL", "name": "General Liability (synthetic)", "lob": "general_liability",
        "forms": [
            ("GL-F01", "Commercial General Liability Coverage Form - Occurrence", True, True,
             "Covers bodily injury, property damage, and personal and advertising injury on an occurrence basis, plus premises medical payments."),
            ("GL-F02", "Commercial General Liability Declarations", True, False,
             "Shows the named insured, limits of insurance, classifications, premium bases and premium."),
            ("GL-F03", "Additional Insured - Owners, Lessees or Contractors", False, False,
             "Adds persons or organizations the insured has contracted to cover, for liability caused by the insured's ongoing operations."),
            ("GL-F04", "Primary and Noncontributory Endorsement", False, False,
             "Makes this insurance primary to, and not contributing with, an additional insured's own insurance where required by contract."),
            ("GL-F05", "Waiver of Transfer of Rights of Recovery", False, False,
             "Waives recovery rights against persons or organizations named in the schedule."),
            ("GL-F06", "Exclusion - Designated Professional Services", False, False,
             "Excludes injury or damage arising from rendering or failing to render the professional services named in the schedule."),
            ("GL-F07", "Limitation of Coverage to Designated Premises", False, True,
             "Limits coverage to injury or damage arising from the premises shown and operations necessary or incidental to them."),
            ("GL-F08", "Total Pollution Exclusion", True, False,
             "Excludes injury or damage arising from the actual, alleged or threatened discharge of pollutants."),
        ],
        "rules": [
            ("GL-U01", "Maximum annual sales", "Risks with annual sales above $25,000,000 require referral.",
             {"category": "referral", "field": "annual_sales", "op": "<=", "value": 25000000, "else": "refer"}),
            ("GL-U02", "Ineligible classes", "Class codes G900 through G999 (fireworks, amusement devices, firearms manufacturing) are not eligible.",
             {"category": "eligibility", "field": "class_code", "op": "not_in_range", "value": ["G900", "G999"], "else": "decline"}),
            ("GL-U03", "Subcontracted work", "Contractors subcontracting more than 50% of receipts require referral.",
             {"category": "referral", "field": "subcontracted_share", "op": "<=", "value": 0.50, "applies_to_classes": ["G420", "G425"], "else": "refer"}),
            ("GL-U04", "Subcontractor certificates", "Contractors must obtain certificates of insurance with limits at least equal to their own from all subcontractors.",
             {"category": "underwriting", "field": "subcontracted_share", "op": ">", "value": 0, "then": "require_certificates"}),
            ("GL-U05", "Residential construction", "Contractors with more than 25% residential construction receipts require referral.",
             {"category": "referral", "field": "residential_share", "op": "<=", "value": 0.25, "applies_to_classes": ["G420", "G425"], "else": "refer"}),
            ("GL-U06", "Years in business", "Businesses with fewer than 2 years of operation require referral.",
             {"category": "referral", "field": "years_in_business", "op": ">=", "value": 2, "else": "refer"}),
            ("GL-U07", "Prior loss ratio", "A three-year loss ratio above 65% requires referral.",
             {"category": "referral", "field": "loss_ratio_3yr", "op": "<=", "value": 0.65, "else": "refer"}),
            ("GL-U08", "Maximum limits", "Limits above $2,000,000 per occurrence / $4,000,000 aggregate are not offered.",
             {"category": "limits", "field": "limits", "op": "in", "value": list(GL_ILF), "else": "decline"}),
            ("GL-U09", "Schedule rating range", "Schedule rating may not exceed 25% credit or debit.",
             {"category": "pricing", "field": "schedule_mod", "op": "between", "value": [-0.25, 0.25], "else": "refer"}),
            ("GL-U10", "Minimum premium by class", "Policy premium may not be less than the class minimum in rate table GL-R06.",
             {"category": "pricing", "field": "written_premium", "op": "min", "value_from_table": "GL-R06", "else": "apply_minimum"}),
            ("GL-U11", "Professional services exposure", "Risks with incidental professional services must attach the designated professional services exclusion.",
             {"category": "forms", "field": "professional_services", "op": "==", "value": True, "then": "require_form", "form_code": "GL-F06"}),
            ("GL-U12", "Liquor receipts", "Restaurants with liquor sales above 50% of receipts are not eligible.",
             {"category": "eligibility", "field": "liquor_share", "op": "<=", "value": 0.50, "applies_to_classes": ["G315"], "else": "decline"}),
            ("GL-U13", "Lessor's risk premises limitation", "Lessor's-risk-only risks must attach the designated premises limitation.",
             {"category": "forms", "field": "class_code", "op": "==", "value": "G101", "then": "require_form", "form_code": "GL-F07"}),
        ],
        "rates": [
            ("GL-R01", "Premises/Operations Rates by Class and State", True, rt_gl_prem),
            ("GL-R02", "Products/Completed Operations Rates by Class", False, rt_gl_prod),
            ("GL-R03", "Increased Limits Factors", False, rt_simple("factor relative to $1M/$2M", GL_ILF, "limits")),
            ("GL-R04", "Deductible Credits", False, rt_simple("credit on premium", GL_DEDUCTIBLE, "deductible")),
            ("GL-R05", "Territory Multipliers by State", False, rt_simple("multiplier", STATE_FACTOR, "state")),
            ("GL-R06", "Minimum Premium by Class", False, rt_gl_min),
            ("GL-R07", "Endorsement Charges", False, rt_gl_endt),
        ],
    },
]

NAME_A = ["Cedar", "Summit", "Harbor", "Blue Heron", "Iron Creek", "Maple", "Redstone", "Silver Lake", "Prairie",
          "Coastal", "Granite", "Willow", "Northgate", "Sunrise", "Timberline", "Riverbend", "Oakmont", "Lone Pine",
          "Bayview", "Highland", "Copperfield", "Eastwind", "Fox Hollow", "Juniper", "Kestrel", "Meadowbrook"]
NAME_SUFFIX = ["LLC", "Inc.", "Co.", "Group LLC", "Partners", "Enterprises Inc."]
CA_INDUSTRY = ["Logistics", "Delivery", "Plumbing Services", "Landscaping", "Freight", "Courier", "Supply", "Moving"]
WC_INDUSTRY = {"S101": "Consulting", "S205": "Outfitters", "S310": "Kitchen & Grill", "S412": "Fabrication",
               "S518": "Distribution", "S620": "Builders", "S725": "Lawn & Garden", "S830": "Transport"}
GL_INDUSTRY = {"G101": "Properties", "G210": "Boutique", "G315": "Bistro", "G420": "Electric",
               "G425": "Plumbing", "G530": "Woodworks", "G640": "Cleaning Services", "G750": "Landscapes"}


# =====================================================================
# Generation
# =====================================================================
class Universe:
    def __init__(self, seed, as_of):
        self.rng = random.Random(seed)
        self.as_of = as_of
        self.lines = []
        self.artifacts = {}   # (product_code, artifact_code) -> [(version, start, end, id, attributes)]
        self.counts = {}

    def emit(self, s):
        self.lines.append(s)

    def valid(self, product, code, on):
        for ver, start, end, aid, attrs in self.artifacts[(product, code)]:
            if start <= on and (end is None or on < end):
                return aid, attrs
        raise ValueError(f"no version of {code} in force on {on}")

    def name(self, industry):
        return f"{self.rng.choice(NAME_A)} {industry} {self.rng.choice(NAME_SUFFIX)}"

    # ---------------- catalogue ----------------
    def build_catalogue(self):
        self.emit("-- ---------------- products ----------------")
        for p in PRODUCTS:
            pid = uid("product", p["code"])
            p["id"] = pid
            self.emit(f"INSERT INTO product (id, code, name, line_of_business, jurisdiction, is_synthetic) VALUES "
                      f"({q(pid)}, {q(p['code'])}, {q(p['name'])}, {q(p['lob'])}, 'US', true);")

        for p in PRODUCTS:
            self.emit(f"\n-- ---------------- {p['name']}: artifacts ----------------")
            rows = []
            for code, title, mandatory, versioned, summary in p["forms"]:
                for ver, start, end in versions(versioned):
                    edition = start.strftime("%m/%Y")
                    body = (f"SYNTHETIC SAMPLE FORM - NOT A REAL INSURANCE FORM. {code} {title} (edition {edition}). "
                            f"{summary}")
                    if ver == "2":
                        body += (" This edition revises the prior edition's definitions section and updates "
                                 "the conditions for notice of cancellation.")
                    attrs = {"form_kind": "base" if mandatory and code.endswith(("F01", "F02")) else
                             ("mandatory" if mandatory else "optional_endorsement"),
                             "edition": edition}
                    rows.append((code, ver, "form", f"{title} ({edition})", body, start, end, attrs))
            for code, title, text, logic in p["rules"]:
                rows.append((code, "1", "rule", title, text, V1_START, None, {"rule_code": code, **logic}))
            for code, title, versioned, builder in p["rates"]:
                for ver, start, end in versions(versioned):
                    data = builder(ver)
                    body = f"SYNTHETIC RATE TABLE. {title}. Unit: {data['unit']}."
                    rows.append((code, ver, "rate", title, body, start, end, {"table_code": code, **data}))

            for code, ver, typ, title, body, start, end, attrs in rows:
                aid = uid("artifact", p["code"], code, ver)
                self.artifacts.setdefault((p["code"], code), []).append((ver, start, end, aid, attrs))
                self.emit("INSERT INTO artifact (id, product_id, type, artifact_code, version, title, body, attributes, "
                          "effective_date, expiration_date, is_synthetic) VALUES "
                          f"({q(aid)}, {q(p['id'])}, {q(typ)}, {q(code)}, {q(ver)}, {q(title)}, {q(body)}, "
                          f"{q(attrs)}, {q(start)}, {q(end)}, true);")
                self.counts[typ] = self.counts.get(typ, 0) + 1

    # ---------------- policies ----------------
    def eff_date(self):
        return self.as_of - dt.timedelta(days=self.rng.randint(0, 364))

    def sched(self):
        return self.rng.choice([-0.25, -0.20, -0.15, -0.10, -0.05, 0.0, 0.0, 0.05, 0.10, 0.15])

    def policy_ca(self, i):
        rng, P = self.rng, "SYN-CA"
        eff, state = self.eff_date(), rng.choice(STATES)
        fleet = max(1, min(50, int(rng.expovariate(1 / 7)) + 1))
        vehicles = []
        for _ in range(fleet):
            cls = rng.choices(list(CA_CLASSES), weights=[25, 20, 25, 15, 10, 5])[0]
            age = rng.randint(0, 20)
            value = rng.randint(15, 180) * 1000 if cls in ("HT", "XHT", "MT") else rng.randint(12, 65) * 1000
            vehicles.append({"class": cls, "age": age, "stated_value": value})
        radius = rng.choices(list(CA_RADIUS), weights=[60, 30, 10])[0]
        limit = rng.choices(list(CA_ILF), weights=[20, 65, 15])[0]
        exp_band = rng.choices(list(CA_EXPERIENCE), weights=[10, 25, 35, 30])[0]
        ded = rng.choice(list(CA_PD_DED))
        has_heavy = any(v["class"] in ("MT", "HT", "XHT") for v in vehicles)
        ex = {
            "fleet_size": fleet, "vehicles": vehicles, "radius_class": radius, "liability_limit": int(limit),
            "avg_experience_band": exp_band, "pd_deductible": int(ded), "hazmat_hauling": False,
            "years_in_business": rng.randint(1, 2) if rng.random() < 0.05 else rng.randint(3, 40),
            "max_vehicle_age": max(v["age"] for v in vehicles),
            "loss_ratio_3yr": r2(rng.uniform(0.70, 0.85)) if rng.random() < 0.05 else r2(rng.uniform(0.0, 0.70)),
            "min_driver_age": rng.randint(21, 35) if has_heavy else rng.randint(18, 35),
            "max_major_violations_per_driver": rng.choices([0, 1], weights=[80, 20])[0],
            "schedule_mod": self.sched(),
        }
        forms = [f[0] for f in PRODUCTS[0]["forms"] if f[2]]
        if rng.random() < 0.6: forms.append("CA-F04")
        if state in ("NY", "FL") or rng.random() < 0.5: forms.append("CA-F05")
        if rng.random() < 0.25: forms.append("CA-F06")
        if rng.random() < 0.30: forms.append("CA-F07")

        _, base = self.valid(P, "CA-R01", eff)
        base_rate = {(r["vehicle_class"], r["state"]): r["rate"] for r in base["rows"]}
        liab = sum(base_rate[(v["class"], state)] for v in vehicles) * CA_ILF[limit] * CA_RADIUS[radius] * CA_EXPERIENCE[exp_band]
        pd = 0.0
        for v in vehicles:
            rate = next(b[3] for b in CA_AGE_BANDS if b[1] <= v["age"] <= b[2])
            pd += v["stated_value"] / 100 * rate
        pd *= CA_PD_DED[ded]
        subtotal = (liab + pd) * (1 + ex["schedule_mod"])
        hno = 250 * STATE_FACTOR[state] if "CA-F04" in forms else 0.0
        premium = max(1500.0, subtotal + hno)
        ex["rating"] = {"liability": r2(liab), "physical_damage": r2(pd), "hired_non_owned": r2(hno),
                        "minimum_applied": subtotal + hno < 1500, "rate_table_version": self.version_of(P, "CA-R01", eff)}
        ex["uw_referrals"] = [c for c, cond in [("CA-U04", ex["years_in_business"] < 3),
                                                ("CA-U06", ex["loss_ratio_3yr"] > 0.70)] if cond]
        rates = [r[0] for r in PRODUCTS[0]["rates"] if r[0] != "CA-R07" or "CA-F04" in forms]
        return P, f"SYN-CA-{100001 + i}", self.name(rng.choice(CA_INDUSTRY)), state, eff, ex, premium, forms + rates

    def policy_wc(self, i):
        rng, P = self.rng, "SYN-WC"
        eff, state = self.eff_date(), rng.choice(STATES)
        n_cls = rng.choices([1, 2, 3], weights=[50, 35, 15])[0]
        classes = rng.sample(list(WC_CLASSES), n_cls)
        if n_cls > 1 and "S101" not in classes and rng.random() < 0.6:
            classes[-1] = "S101"   # most businesses also have clerical staff
        payroll, employees = [], 0
        for c in classes:
            emp = max(1, int(rng.expovariate(1 / 20)) + 1)
            employees += emp
            wage = WC_CLASSES[c][2] * rng.uniform(0.85, 1.20)
            payroll.append({"class_code": c, "employees": emp, "payroll": int(emp * wage // 100 * 100)})
        mod = r2(rng.triangular(0.70, 1.50, 0.95))
        el = rng.choices(list(WC_EL_LIMITS), weights=[45, 40, 15])[0]
        ded = rng.choices(list(WC_DEDUCTIBLE), weights=[70, 15, 10, 5])[0]
        ex = {
            "payroll_by_class": payroll, "class_codes": classes, "employee_count": employees,
            "experience_mod": mod, "el_limits": el, "deductible": int(ded), "schedule_mod": self.sched(),
            "uses_subcontractors": rng.random() < 0.3, "out_of_state_employees": rng.random() < 0.2,
            "prior_coverage_12m": rng.random() > 0.05, "uslh_exposure": False,
            "drug_free_certified": state in ("FL", "GA") and rng.random() < 0.4,
            "safety_program": employees > 50 or rng.random() < 0.3,
        }
        forms = [f[0] for f in PRODUCTS[1]["forms"] if f[2]]
        if rng.random() < 0.35: forms.append("WC-F03")
        if rng.random() < 0.10: forms.append("WC-F04")
        if rng.random() < 0.10: forms.append("WC-F05")
        if ex["out_of_state_employees"]: forms.append("WC-F07")

        _, manual_tbl = self.valid(P, "WC-R01", eff)
        rate = {(r["class_code"], r["state"]): r["rate"] for r in manual_tbl["rows"]}
        total_payroll = sum(p["payroll"] for p in payroll)
        manual = sum(p["payroll"] / 100 * rate[(p["class_code"], state)] for p in payroll)
        manual *= (1 + WC_EL_LIMITS[el]) * (1 - WC_DEDUCTIBLE[ded])
        standard = manual * mod * (1 + ex["schedule_mod"])
        if ex["drug_free_certified"]:
            standard *= 0.95
        discount = sum(max(0.0, min(standard, hi if hi else standard) - lo) * d for lo, hi, d in WC_DISCOUNT)
        terror = total_payroll / 100 * WC_TERRORISM[state]
        premium = standard - discount + terror + WC_EXPENSE_CONSTANT[state]
        min_applied = premium < 750
        premium = max(750.0, premium)
        ex["rating"] = {"manual_premium": r2(manual), "standard_premium": r2(standard), "premium_discount": r2(discount),
                        "terrorism": r2(terror), "expense_constant": WC_EXPENSE_CONSTANT[state],
                        "minimum_applied": min_applied, "rate_table_version": self.version_of(P, "WC-R01", eff)}
        ex["uw_referrals"] = [c for c, cond in [("WC-U02", mod > 1.25), ("WC-U05", not ex["prior_coverage_12m"])] if cond]
        rates = [r[0] for r in PRODUCTS[1]["rates"]]
        industry = WC_INDUSTRY[classes[0]]
        return P, f"SYN-WC-{200001 + i}", self.name(industry), state, eff, ex, premium, forms + rates

    def policy_gl(self, i):
        rng, P = self.rng, "SYN-GL"
        eff, state = self.eff_date(), rng.choice(STATES)
        cls = rng.choice(list(GL_CLASSES))
        sales = int(10 ** rng.uniform(5.3, 7.3) // 1000 * 1000)   # ~$200k to ~$20M
        limits = rng.choices(list(GL_ILF), weights=[20, 65, 15])[0]
        ded = rng.choices(list(GL_DEDUCTIBLE), weights=[55, 25, 12, 8])[0]
        contractor = cls in ("G420", "G425")
        ex = {
            "class_code": cls, "annual_sales": sales, "limits": limits, "deductible": int(ded),
            "schedule_mod": self.sched(),
            "years_in_business": rng.randint(0, 1) if rng.random() < 0.05 else rng.randint(2, 45),
            "loss_ratio_3yr": r2(rng.uniform(0.65, 0.80)) if rng.random() < 0.05 else r2(rng.uniform(0.0, 0.65)),
            "subcontracted_share": r2(rng.uniform(0.0, 0.6)) if contractor else 0.0,
            "residential_share": r2(rng.uniform(0.0, 0.35)) if contractor else 0.0,
            "liquor_share": r2(rng.uniform(0.05, 0.45)) if cls == "G315" else 0.0,
            "professional_services": cls in ("G420", "G425") and rng.random() < 0.2,
        }
        forms = [f[0] for f in PRODUCTS[2]["forms"] if f[2]]
        if contractor or rng.random() < 0.3: forms.append("GL-F03")
        if "GL-F03" in forms and rng.random() < 0.6: forms.append("GL-F04")
        if rng.random() < 0.35: forms.append("GL-F05")
        if ex["professional_services"]: forms.append("GL-F06")
        if cls == "G101": forms.append("GL-F07")

        _, prem_tbl = self.valid(P, "GL-R01", eff)
        rate = {(r["class_code"], r["state"]): r["rate"] for r in prem_tbl["rows"]}
        premops = sales / 1000 * rate[(cls, state)]
        prodco = sales / 1000 * GL_CLASSES[cls][2] * STATE_FACTOR[state]
        base = (premops + prodco) * GL_ILF[limits] * (1 - GL_DEDUCTIBLE[ded]) * (1 + ex["schedule_mod"])
        endt = sum(c for f, c in GL_ENDT_CHARGE.items() if f in forms)
        minimum = GL_CLASSES[cls][3]
        premium = max(float(minimum), base + endt)
        ex["rating"] = {"premises_operations": r2(premops), "products_completed_ops": r2(prodco),
                        "endorsement_charges": endt, "minimum_applied": base + endt < minimum,
                        "rate_table_version": self.version_of(P, "GL-R01", eff)}
        ex["uw_referrals"] = [c for c, cond in [
            ("GL-U03", contractor and ex["subcontracted_share"] > 0.50),
            ("GL-U05", contractor and ex["residential_share"] > 0.25),
            ("GL-U06", ex["years_in_business"] < 2),
            ("GL-U07", ex["loss_ratio_3yr"] > 0.65)] if cond]
        rates = [r[0] for r in PRODUCTS[2]["rates"] if r[0] != "GL-R07" or endt > 0]
        return P, f"SYN-GL-{300001 + i}", self.name(GL_INDUSTRY[cls]), state, eff, ex, premium, forms + rates

    def version_of(self, product, code, on):
        for ver, start, end, _, _ in self.artifacts[(product, code)]:
            if start <= on and (end is None or on < end):
                return ver

    def build_policies(self, n):
        makers = [self.policy_ca, self.policy_wc, self.policy_gl]
        pid_by_code = {p["code"]: p["id"] for p in PRODUCTS}
        self.emit("\n-- ---------------- in-force policies ----------------")
        links = []
        for i in range(n):
            P, number, insured, state, eff, ex, premium, art_codes = makers[i % 3](i // 3)
            pol_id = uid("policy", number)
            self.emit("INSERT INTO in_force_policy (id, policy_number, product_id, insured_name, state, effective_date, "
                      "expiration_date, status, exposure, written_premium, is_synthetic) VALUES "
                      f"({q(pol_id)}, {q(number)}, {q(pid_by_code[P])}, {q(insured)}, {q(state)}, {q(eff)}, "
                      f"{q(add_year(eff))}, 'in_force', {q(ex)}, {q(r2(premium))}, true);")
            for code in art_codes:
                aid, _ = self.valid(P, code, eff)
                links.append((pol_id, aid))
        self.emit("\n-- ---------------- policy <-> artifact links ----------------")
        for k in range(0, len(links), 500):
            chunk = links[k:k + 500]
            self.emit("INSERT INTO policy_artifact (policy_id, artifact_id) VALUES\n  " +
                      ",\n  ".join(f"({q(a)}, {q(b)})" for a, b in chunk) + ";")
        self.counts["policies"] = n
        self.counts["policy_links"] = len(links)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--policies", type=int, default=300, help="number of in-force policies (100-500 recommended)")
    ap.add_argument("--seed", type=int, default=42)
    ap.add_argument("--as-of", default="2026-09-25", help="policies are in force on this date (YYYY-MM-DD)")
    ap.add_argument("--out", default="seed-data.sql")
    a = ap.parse_args()
    as_of = dt.date.fromisoformat(a.as_of)

    u = Universe(a.seed, as_of)
    u.build_catalogue()
    u.build_policies(a.policies)

    seed_user = uid("user", SEED_USER_EMAIL)
    header = [
        "-- =====================================================================",
        "-- RegBridge synthetic test universe  (generated - do not edit by hand)",
        f"-- generator: generate_synthetic.py --policies {a.policies} --seed {a.seed} --as-of {a.as_of}",
        f"-- contents : {u.counts}",
        "-- ALL DATA IS FICTITIOUS. Remove with 900_remove_synthetic.sql.",
        "-- =====================================================================",
        "\\set ON_ERROR_STOP on",
        "BEGIN;",
        "DO $$ BEGIN",
        "  IF EXISTS (SELECT 1 FROM product WHERE is_synthetic) THEN",
        "    RAISE EXCEPTION 'Synthetic data already loaded - run 900_remove_synthetic.sql first';",
        "  END IF;",
        "END $$;",
        "INSERT INTO app_user (id, email, display_name, role) VALUES "
        f"({q(seed_user)}, {q(SEED_USER_EMAIL)}, 'Synthetic data seeder', 'admin') "
        "ON CONFLICT ((lower(email))) DO NOTHING;",
        f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(seed_user)}, true); END $$;  -- audit rows attributed to the seeder",
        "",
    ]
    with open(a.out, "w", encoding="utf-8") as f:
        f.write("\n".join(header + u.lines + ["", "COMMIT;", ""]))
    print(f"wrote {a.out}: {u.counts}")


if __name__ == "__main__":
    main()
