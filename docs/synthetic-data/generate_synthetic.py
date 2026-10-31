#!/usr/bin/env python3
"""
RegBridge synthetic test universe generator (Indian general insurance, IRDAI scope).

Creates, as one SQL file for regbridge_dev:
  * 3 commercial general insurance products - Commercial Vehicle Package
    (goods carrying), Employees' Compensation, Commercial General Liability -
    each with forms, underwriting rules, rate tables and guidelines;
  * in-force policies whose premiums (INR) are calculated from the rate
    tables in force on each policy's start date, with GST and state stamp
    duty shown separately;
  * a fictitious regulator with 3 regulations, source snapshots and 10
    current requirements (plus 1 superseded wording) modelled on IRDAI topics;
  * AI-suggested requirement <-> artifact mappings: most pending, one approved
    and one rejected by a synthetic reviewer;
  * earlier approved mappings that later changes made stale (for the change
    impact report): three on the superseded 11(3) wording, and five on
    artifact versions that have a newer version (one of them, CVP-R06 v1,
    expires on 2027-01-01 when CVP-R06 v2 starts; one already re-approved
    on the new version);
  * 6 synthetic users: the seeder (admin), Reviewer A (makes the seed's two
    decisions), Reviewer B (active reviewer), Reviewer C (inactive reviewer),
    a Viewer, and the AI service account (role service, never reviews), so
    every review-permission case can be tried in dev;
  * every AI suggestion comes from one synthetic suggestion run of the AI
    service account (model synthetic-mapper 0.1) and carries a rationale;
  * 3 confirmed applicability decisions ("requirement does not apply to
    product"), each proposed by one reviewer and confirmed by the other
    (maker-checker): free-look x the motor product, and the motor-only
    circular x the liability and employees' compensation products.

EVERYTHING IS FICTITIOUS: regulator, regulation text, form numbers, rates,
third-party premiums, stamp duty figures and insured names. Do not use any
of it for real pricing or compliance. Simplification: a single 18% GST rate
is applied to the whole net premium.

Usage:
    python generate_synthetic.py                       # 300 policies, seed 42
    python generate_synthetic.py --policies 500 --seed 7 --as-of 2026-09-25 \
        --out seed-data.sql

Same seed + same arguments => byte-identical output (stable UUIDs), so the
file is safe to regenerate and commit.
"""
import argparse
import datetime as dt
import hashlib
import json
import math
import os
import random
import sys
import uuid
from decimal import Decimal

NS = uuid.UUID("5b0a7c1e-3d2f-4e6a-9c1b-7a8e2f4d6b10")
IST = dt.timezone(dt.timedelta(hours=5, minutes=30))
V1_START = dt.date(2024, 4, 1)      # first edition of every synthetic artifact (start of FY 2024-25)
REVISION = dt.date(2026, 4, 1)      # date some wordings / rate tables were revised (start of FY 2026-27)
CVP_R06_REVISION = dt.date(2027, 1, 1)  # a revision still to come: CVP-R06 v1 expires, v2 starts
SEED_USER_EMAIL = "seed-bot@regbridge.local"
REVIEWER_EMAIL = "reviewer.a@regbridge.local"
# Extra users for trying review permissions (none of them decide anything in the seed).
# (email, display name, role, is_active)
EXTRA_USERS = [
    ("reviewer.b@regbridge.local", "Synthetic Reviewer B", "reviewer", True),
    ("reviewer.c@regbridge.local", "Synthetic Reviewer C (inactive)", "reviewer", False),
    ("viewer@regbridge.local", "Synthetic Viewer", "viewer", True),
    ("ai-service@regbridge.local", "Synthetic AI service", "service", True),
]
# DEMO CREDENTIALS (V9) - synthetic data only, documented on purpose, never usable on real data: the database
# refuses synthetic credentials where regbridge.data_kind = 'real', and the app refuses synthetic logins there.
# Every synthetic person (not the AI service) logs in with DEMO_PASSWORD; the hash is precomputed (BCrypt, cost 10)
# so that seed-data.sql stays identical from run to run.
DEMO_PASSWORD = "RegBridge-Demo-2026"
DEMO_PASSWORD_HASH = "$2b$10$/kNeysyH3SmUSClSYSJjPul3KmmsFq44Z9zhDWuyFkitoTLZI87Yi"
# The synthetic AI service's demo API key: rbk_<key id>_<secret>; only the key id and SHA-256(secret) are stored.
DEMO_API_KEY_ID = "demoaisvc001"
DEMO_API_KEY_SECRET = "SYNTHETIC-demo-key-not-secret-0123456789abc"
DEMO_API_KEY = f"rbk_{DEMO_API_KEY_ID}_{DEMO_API_KEY_SECRET}"
DEMO_API_KEY_HASH = hashlib.sha256(DEMO_API_KEY_SECRET.encode("utf-8")).hexdigest()

# The one suggestion run that produced every seed AI suggestion (V8: strict traceability)
AI_SERVICE_EMAIL = "ai-service@regbridge.local"
SEED_RUN_MODEL = ("synthetic-mapper", "0.1")
SEED_RUN_AT = dt.datetime(2025, 6, 1, 9, 0, tzinfo=IST)   # before the earliest seed decision (2025-06-10)


# Warnings the AI attached to some suggestions (V8 mapping.flags), keyed by (requirement key, product, code)
SUGGESTION_FLAGS = {
    # CGL-G02 still promises resolution in 15 days; the current 11(3) wording says 14
    ("grievance_resolve", "SYN-CGL", "CGL-G02"): ["number_mismatch: 15 days vs 14 days"],
    # the free-look requirement excludes motor policies, and SYN-CVP is a motor policy
    ("free_look", "SYN-CVP", "CVP-W01"): ["possible_exclusion: Regulation 6(1) excludes motor insurance policies",
                                          "low_confidence: wording match only"],
}


def flags_sql(key):
    """SQL for the flags of one seed suggestion: an array literal, or NULL."""
    flags = SUGGESTION_FLAGS.get(key)
    return "ARRAY[" + ", ".join(q(f) for f in flags) + "]::text[]" if flags else "NULL"


def rationale(req_key, code, version):
    """A short fictitious explanation, as the AI service would give one."""
    return (f"[FICTITIOUS RATIONALE] {code} v{version} appears to address the "
            f"{req_key.replace('_v1', ' (earlier wording)').replace('_', ' ')} requirement.")
REVIEWED_AT = dt.datetime(2026, 9, 20, 11, 30, tzinfo=IST)
# Applicability decisions (V5): (requirement key, product code, proposer, confirmer, reason)
APPLICABILITY_DECIDED_AT = dt.datetime(2026, 9, 22, 11, 0, tzinfo=IST)
APPLICABILITY = [
    ("free_look", "SYN-CVP", "a", "b",
     "Regulation 6(1) excludes motor insurance policies from the free-look period; SYN-CVP is a motor policy."),
    ("motor_tp_certificate", "SYN-CGL", "b", "a",
     "Motor-only circular (certificate of insurance); SYN-CGL is a liability product, not motor insurance."),
    ("motor_tp_certificate", "SYN-ECP", "b", "a",
     "Motor-only circular (certificate of insurance); SYN-ECP is an employees' compensation product, not motor insurance."),
]

STATES = ["MH", "KA", "TN", "DL", "GJ", "UP", "WB", "TG"]
GST_PCT = 18
# ILLUSTRATIVE stamp duty: INR per INR 1,000 of net premium, minimum INR 1 (not real state rates)
STAMP_DUTY_PER_1000 = {"MH": 0.20, "KA": 0.10, "TN": 0.15, "DL": 0.10, "GJ": 0.20, "UP": 0.25, "WB": 0.15, "TG": 0.10}
# registration city -> motor zone (A = large metros, B = other large cities, C = rest)
CITIES = {
    "MH": [("Mumbai", "A"), ("Pune", "A"), ("Nagpur", "B"), ("Nashik", "C")],
    "KA": [("Bengaluru", "A"), ("Mysuru", "C"), ("Hubballi", "C")],
    "TN": [("Chennai", "A"), ("Coimbatore", "C"), ("Madurai", "C")],
    "DL": [("New Delhi", "A")],
    "GJ": [("Ahmedabad", "A"), ("Gandhinagar", "B"), ("Surat", "C")],
    "UP": [("Lucknow", "B"), ("Kanpur", "C"), ("Noida", "C")],
    "WB": [("Kolkata", "A"), ("Siliguri", "C"), ("Durgapur", "C")],
    "TG": [("Hyderabad", "A"), ("Warangal", "C")],
}


def uid(*parts):
    return str(uuid.uuid5(NS, "/".join(str(p) for p in parts)))


def q(v):
    """SQL literal."""
    if v is None:
        return "NULL"
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, (int, Decimal)):
        return str(v)
    if isinstance(v, float):
        return f"{v:.3f}"
    if isinstance(v, dt.datetime):          # before date: datetime is a subclass of date
        return f"'{v.isoformat()}'"
    if isinstance(v, dt.date):
        return f"'{v.isoformat()}'"
    if isinstance(v, (dict, list)):
        return "'" + json.dumps(v, separators=(",", ":"), ensure_ascii=False).replace("'", "''") + "'::jsonb"
    return "'" + str(v).replace("'", "''") + "'"


def r2(x):
    return round(x + 1e-9, 2)


def r3(x):
    return round(x + 1e-9, 3)


def lakh_crore(n):
    return f"₹{n / 1e7:g} crore" if n >= 1e7 else f"₹{n / 1e5:g} lakh"


def versions(versioned):
    """versioned: False (one version), True (revised on REVISION) or the date of the revision."""
    if versioned:
        revision = versioned if isinstance(versioned, dt.date) else REVISION
        return [(1, V1_START, revision), (2, revision, None)]
    return [(1, V1_START, None)]


def add_year(d):
    try:
        return d.replace(year=d.year + 1)
    except ValueError:  # 29 Feb
        return d.replace(year=d.year + 1, day=28)


def premium_split(net, state):
    """Net premium -> (net, GST, stamp duty, total) as exact 2-decimal amounts."""
    net_p = int(round(net * 100))                        # paise
    gst_p = (net_p * GST_PCT + 50) // 100
    stamp_p = max(1, math.ceil(net_p / 100 / 1000 * STAMP_DUTY_PER_1000[state])) * 100
    return tuple(Decimal(p).scaleb(-2) for p in (net_p, gst_p, stamp_p, net_p + gst_p + stamp_p))


# =====================================================================
# Rate data (all ILLUSTRATIVE)
# =====================================================================
SHORT_PERIOD = [(1, 0.20), (3, 0.40), (6, 0.60), (8, 0.80), (12, 1.00)]  # months on cover up to -> share retained

# --- Commercial vehicle (goods carrying) ---
CVP_GVW = {  # band: (description, base OD rate % of IDV, annual TP premium INR, list price range in lakh)
    "UPTO_7500":   ("Up to 7,500 kg GVW",       1.60, 12500, (6, 14)),
    "7501_12000":  ("7,501 - 12,000 kg GVW",    1.65, 21000, (12, 22)),
    "12001_20000": ("12,001 - 20,000 kg GVW",   1.70, 29500, (18, 32)),
    "20001_40000": ("20,001 - 40,000 kg GVW",   1.75, 36000, (28, 48)),
    "OVER_40000":  ("Above 40,000 kg GVW",      1.80, 41500, (40, 65)),
}
CVP_ZONE = {"A": 1.00, "B": 0.98, "C": 0.96}
CVP_AGE_BANDS = [("0_5", 0, 5, 1.00), ("6_7", 6, 7, 1.03), ("8_PLUS", 8, 99, 1.06)]
CVP_IDV_DEP = [(0, 0, 0.05), (1, 1, 0.15), (2, 2, 0.20), (3, 3, 0.30), (4, 4, 0.40),
               (5, 6, 0.50), (7, 10, 0.60), (11, 15, 0.70)]   # completed years -> depreciation
CVP_NCB = [(0, 0.00), (1, 0.20), (2, 0.25), (3, 0.35), (4, 0.45), (5, 0.50)]  # claim-free years (5 = 5+)
CVP_ADDONS = {"nil_depreciation_pct_of_idv": 0.35, "pa_owner_driver_15_lakh": 320,
              "ll_paid_driver_per_person": 60, "geographical_extension": 500}
CVP_MIN_OD = 2000
CVP_DISCOUNTS = [0.0, 0.05, 0.10, 0.15, 0.20, 0.25, 0.30, 0.35, 0.40]

# --- Employees' compensation ---
EC_CLASSES = {  # class: (occupation, rate per mille of annual wages, typical monthly wage INR)
    "EC01": ("Office and clerical staff",                 0.60, 35000),
    "EC02": ("Shop and retail staff",                     1.80, 18000),
    "EC03": ("Hotel and restaurant staff",                2.50, 16000),
    "EC04": ("Textile mill workers",                      4.00, 17000),
    "EC05": ("Light engineering workshop",                5.00, 22000),
    "EC06": ("Warehouse loaders and handlers",            6.50, 16000),
    "EC07": ("Building construction workers",           12.00, 18000),
    "EC08": ("Drivers and cleaners of goods vehicles",    9.00, 20000),
}
EC_MEDICAL = {"25000": 0.10, "50000": 0.15, "100000": 0.22}   # medical extension limit per employee -> loading
EC_EXT_LOADING = {"occupational_disease": 0.10, "contractors_employees": 0.05}
EC_MIN = 2500
EC_INDUSTRY = {"EC01": "Consultants", "EC02": "Traders", "EC03": "Hospitality", "EC04": "Textiles",
               "EC05": "Engineering Works", "EC06": "Warehousing", "EC07": "Constructions", "EC08": "Carriers"}

# --- Commercial general liability ---
CG_CLASSES = {  # class: (description, rate per mille of AOY limit, minimum premium INR)
    "CG01": ("IT / ITeS office",                  1.20,  7500),
    "CG02": ("Restaurant",                        3.00, 10000),
    "CG03": ("Retail showroom",                   2.00,  8000),
    "CG04": ("Textile mill",                      3.50, 15000),
    "CG05": ("Pharmaceutical manufacturing",      4.50, 25000),
    "CG06": ("Auto component manufacturing",      4.00, 20000),
    "CG07": ("Hotel",                             3.20, 12000),
    "CG08": ("Warehouse",                         2.50, 10000),
}
CG_MANUFACTURING = {"CG04", "CG05", "CG06"}
CG_LIMITS = {5000000: 1.00, 10000000: 0.85, 20000000: 0.72, 50000000: 0.58, 100000000: 0.48}  # AOY -> rate factor
CG_TURNOVER = [(0, 100000000, 1.00), (100000000, 500000000, 1.15), (500000000, 1000000000, 1.30)]
CG_RATIO = {"1:1": 0.85, "1:2": 0.95, "1:3": 1.00}
CG_JURIS = {"india": 1.00, "worldwide_excl_usa_canada": 1.25}
CG_DED = {"0": 0.00, "25000": 0.05, "50000": 0.08, "100000": 0.12}
CG_EXT = {"CGL-E02": ("loading", 0.10), "CGL-E03": ("flat", 2500), "CGL-E04": ("loading", 0.05)}
CG_INDUSTRY = {"CG01": "Infotech", "CG02": "Foods", "CG03": "Retail", "CG04": "Textile Mills",
               "CG05": "Pharmaceuticals", "CG06": "Auto Components", "CG07": "Hotels", "CG08": "Logistics Parks"}


# =====================================================================
# Rate-table builders: fn(version) -> {"unit":..., "rows":[...]}
# Version 2 of a revised table applies a filed rate change.
# =====================================================================
SHORT_PERIOD_V2 = [(1, 0.25), (3, 0.45), (6, 0.65), (8, 0.85), (12, 1.00)]  # CVP-R06 v2 (from 2027-01-01)


def rt_short_period(v):
    return {"unit": "share of annual premium retained on cancellation by the insured",
            "rows": [{"months_on_cover_up_to": m, "retained_share": s}
                     for m, s in (SHORT_PERIOD_V2 if v == 2 else SHORT_PERIOD)]}


def rt_cvp_od(v):
    m = 1.04 if v == 2 else 1.0
    return {"unit": "own damage rate, % of IDV",
            "rate_change_vs_prior": "+4.0%" if v == 2 else None,
            "rows": [{"gvw_band": b, "zone": z, "age_band": a, "rate_pct": r3(base * zf * af * m)}
                     for b, (_, base, _, _) in CVP_GVW.items()
                     for z, zf in CVP_ZONE.items()
                     for a, _, _, af in CVP_AGE_BANDS]}


def rt_cvp_tp(v):
    return {"unit": "annual third-party liability premium, INR (ILLUSTRATIVE - not the notified premium)",
            "rows": [{"gvw_band": b, "description": d, "premium": tp} for b, (d, _, tp, _) in CVP_GVW.items()]}


def rt_cvp_dep(v):
    return {"unit": "depreciation on listed selling price for IDV, by completed vehicle age",
            "rows": [{"from_years": lo, "to_years": hi, "depreciation": d} for lo, hi, d in CVP_IDV_DEP]}


def rt_cvp_ncb(v):
    return {"unit": "no claim bonus on own damage premium",
            "rows": [{"claim_free_years": y, "ncb": n} for y, n in CVP_NCB]}


def rt_cvp_addons(v):
    return {"unit": "add-on premiums (INR unless stated)",
            "rows": [{"add_on": k, "value": val} for k, val in CVP_ADDONS.items()]}


def rt_ec_rates(v):
    m = 0.97 if v == 2 else 1.0
    return {"unit": "rate per mille (per ₹1,000) of annual wages",
            "rate_change_vs_prior": "-3.0%" if v == 2 else None,
            "rows": [{"class_code": c, "occupation": d, "rate_per_mille": r3(r * m)}
                     for c, (d, r, _) in EC_CLASSES.items()]}


def rt_ec_medical(v):
    return {"unit": "loading on premium for medical expenses extension, by limit per employee",
            "rows": [{"limit_per_employee": int(k), "loading": f} for k, f in EC_MEDICAL.items()]}


def rt_ec_ext(v):
    return {"unit": "loading on premium", "rows": [{"extension": k, "loading": f} for k, f in EC_EXT_LOADING.items()]}


def rt_cg_base(v):
    m = 1.05 if v == 2 else 1.0
    return {"unit": "rate per mille of any-one-year (AOY) limit; minimum premium in INR",
            "rate_change_vs_prior": "+5.0%" if v == 2 else None,
            "rows": [{"class_code": c, "description": d, "rate_per_mille": r3(r * m), "minimum_premium": mp}
                     for c, (d, r, mp) in CG_CLASSES.items()]}


def rt_cg_limits(v):
    return {"unit": "factor on base rate by AOY limit",
            "rows": [{"aoy_limit": n, "label": lakh_crore(n), "factor": f} for n, f in CG_LIMITS.items()]}


def rt_cg_turnover(v):
    return {"unit": "factor by annual turnover (INR); above ₹100 crore refer",
            "rows": [{"from": lo, "to": hi, "factor": f} for lo, hi, f in CG_TURNOVER]}


def rt_cg_ratio_juris(v):
    return {"unit": "factors for AOA:AOY ratio and jurisdiction",
            "rows": [{"aoa_aoy_ratio": k, "factor": f} for k, f in CG_RATIO.items()]
                  + [{"jurisdiction": k, "factor": f} for k, f in CG_JURIS.items()]}


def rt_cg_ded(v):
    return {"unit": "discount by deductible per claim (INR)",
            "rows": [{"deductible": int(k), "discount": f} for k, f in CG_DED.items()]}


def rt_cg_ext(v):
    return {"unit": "extension charges: loading on premium or flat INR",
            "rows": [{"form_code": k, "basis": b, "value": val} for k, (b, val) in CG_EXT.items()]}


# =====================================================================
# Product catalogue
# forms:      (code, title, kind, mandatory?, versioned?, summary)
# rules:      (code, title, text, logic)
# rates:      (code, title, versioned?, builder)
# guidelines: (code, title, text, attributes)
# =====================================================================
CIS_SUMMARY = ("Customer Information Sheet in simple language: scope of cover, major exclusions, sum insured or "
               "limit of indemnity, deductibles, free-look period where applicable, how to make a claim, and "
               "grievance redressal contacts.")

PRODUCTS = [
    {
        "code": "SYN-CVP", "name": "Commercial Vehicle Package Policy - Goods Carrying (synthetic)",
        "lob": "motor_commercial",
        "forms": [
            ("CVP-W01", "Commercial Vehicle Package Policy Wording", "wording", True, True,
             "Section I covers loss of or damage to the insured vehicle up to its IDV; Section II covers the "
             "insured's legal liability to third parties as required by the Motor Vehicles Act, 1988."),
            ("CVP-S01", "Policy Schedule cum Certificate of Insurance", "schedule", True, False,
             "Certificate of insurance and schedule: registration details, period of cover, IDV, third-party "
             "cover, premium for each section, with GST and stamp duty shown separately."),
            ("CVP-C01", "Customer Information Sheet - Commercial Vehicle", "cis", True, False, CIS_SUMMARY),
            ("CVP-E01", "Compulsory Personal Accident Cover for Owner-Driver", "endorsement", False, False,
             "Personal accident cover of ₹15 lakh for the owner-driver while driving, mounting or dismounting the insured vehicle."),
            ("CVP-E02", "Legal Liability to Paid Driver and/or Cleaner", "endorsement", False, False,
             "Covers the insured's legal liability for injury to a paid driver or cleaner employed on the vehicle."),
            ("CVP-E03", "Nil Depreciation Add-on", "endorsement", False, False,
             "Pays partial-loss claims without deduction for depreciation on parts replaced."),
            ("CVP-E04", "Geographical Extension - Neighbouring Countries", "endorsement", False, False,
             "Extends cover to journeys in named neighbouring countries."),
            ("CVP-E05", "Hire Purchase / Lease / Hypothecation Clause", "endorsement", False, False,
             "Records the financier's interest; claims for total loss are paid to the financier."),
        ],
        "rules": [
            ("CVP-U01", "Maximum vehicle age for own damage cover",
             "Vehicles more than 15 years old are eligible for third-party liability cover only.",
             {"category": "eligibility", "field": "vehicle_age_years", "op": "<=", "value": 15, "else": "third_party_only"}),
            ("CVP-U02", "Hazardous goods", "Vehicles carrying hazardous or explosive goods are not eligible.",
             {"category": "eligibility", "field": "hazardous_goods", "op": "==", "value": False, "else": "decline"}),
            ("CVP-U03", "Heavy vehicle referral", "Vehicles above 40,000 kg gross vehicle weight require underwriter referral.",
             {"category": "referral", "field": "gvw_band", "op": "!=", "value": "OVER_40000", "else": "refer"}),
            ("CVP-U04", "Third-party liability is compulsory",
             "Section II (third-party liability) is compulsory under the Motor Vehicles Act and cannot be removed; "
             "every policy must carry the certificate of insurance CVP-S01.",
             {"category": "forms", "then": "require_form", "form_code": "CVP-S01", "section_ii_removable": False}),
            ("CVP-U05", "Compulsory PA cover for owner-driver",
             "Where the registered owner is an individual, the compulsory personal accident cover for the owner-driver "
             "(CVP-E01, ₹15 lakh) must be attached.",
             {"category": "forms", "field": "owner_type", "op": "==", "value": "individual", "then": "require_form", "form_code": "CVP-E01"}),
            ("CVP-U06", "Nil depreciation age limit", "The nil depreciation add-on is available only for vehicles up to 5 years old.",
             {"category": "eligibility", "field": "vehicle_age_years", "op": "<=", "value": 5, "applies_to_form": "CVP-E03", "else": "decline_add_on"}),
            ("CVP-U07", "No claim bonus", "NCB follows the slab in CVP-R04 and is forfeited if a claim was made in the expiring policy.",
             {"category": "pricing", "field": "claim_free_years", "then": "apply_table", "table_code": "CVP-R04"}),
            ("CVP-U08", "IDV calculation",
             "IDV is the manufacturer's listed selling price less depreciation from CVP-R03; a deviation above 10% requires referral.",
             {"category": "pricing", "field": "idv_deviation", "op": "<=", "value": 0.10, "else": "refer"}),
            ("CVP-U09", "Own damage discount limit", "Own damage discount may not exceed 40%; higher discounts require referral.",
             {"category": "pricing", "field": "od_discount", "op": "<=", "value": 0.40, "else": "refer"}),
            ("CVP-U10", "Minimum own damage premium", "The own damage premium after discount and NCB may not be less than ₹2,000.",
             {"category": "pricing", "field": "od_premium", "op": "min", "value": CVP_MIN_OD, "else": "apply_minimum"}),
            ("CVP-U11", "Financed vehicles", "Vehicles under hire purchase, lease or hypothecation must carry clause CVP-E05.",
             {"category": "forms", "field": "financed", "op": "==", "value": True, "then": "require_form", "form_code": "CVP-E05"}),
            ("CVP-U12", "Paid driver liability", "Where a paid driver or cleaner is employed, endorsement CVP-E02 must be attached.",
             {"category": "forms", "field": "paid_drivers", "op": ">", "value": 0, "then": "require_form", "form_code": "CVP-E02"}),
        ],
        "rates": [
            ("CVP-R01", "Own Damage Rates by GVW, Zone and Vehicle Age", True, rt_cvp_od),
            ("CVP-R02", "Third-Party Liability Premium by GVW (illustrative)", False, rt_cvp_tp),
            ("CVP-R03", "IDV Depreciation Schedule", False, rt_cvp_dep),
            ("CVP-R04", "No Claim Bonus Slab", False, rt_cvp_ncb),
            ("CVP-R05", "Add-on Premiums", False, rt_cvp_addons),
            ("CVP-R06", "Short-Period Cancellation Scale", CVP_R06_REVISION, rt_short_period),
        ],
        "guidelines": [
            ("CVP-G01", "Motor Claims Survey and Settlement Guideline",
             "Appoint a surveyor within 48 hours of claim intimation. Surveyor to submit the report within 15 days. "
             "Settle or reject within 30 days of the survey report or last document, whichever is later. Delayed "
             "payments carry interest at bank rate plus 2%.",
             {"survey_appointment_hours": 48, "survey_report_days": 15, "settlement_days": 30, "delay_interest": "bank_rate+2%"}),
            ("CVP-G02", "Grievance Redressal Procedure - Motor",
             "Acknowledge every grievance within 3 days, naming the officer handling it. Resolve within 14 days; "
             "if rejected, give reasons and the escalation route.",
             {"acknowledge_days": 3, "resolve_days": 14}),
        ],
    },
    {
        "code": "SYN-ECP", "name": "Employees' Compensation Policy (synthetic)", "lob": "employees_compensation",
        "forms": [
            ("ECP-W01", "Employees' Compensation Policy Wording", "wording", True, True,
             "Indemnifies the employer against legal liability to pay compensation under the Employees' "
             "Compensation Act, 1923 for injury or death of employees arising out of and in the course of employment."),
            ("ECP-S01", "Policy Schedule - Employees' Compensation", "schedule", True, False,
             "Shows the insured, premises, categories of employees, estimated annual wages and premium."),
            ("ECP-C01", "Customer Information Sheet - Employees' Compensation", "cis", True, False, CIS_SUMMARY),
            ("ECP-E01", "Medical Expenses Extension", "endorsement", False, False,
             "Reimburses medical expenses of injured employees up to the limit per employee in the schedule."),
            ("ECP-E02", "Occupational Disease Extension", "endorsement", False, False,
             "Extends cover to occupational diseases listed in the schedule to the Act."),
            ("ECP-E03", "Contractors' Employees Extension", "endorsement", False, False,
             "Extends cover to employees of contractors engaged by the insured, as principal employer."),
        ],
        "rules": [
            ("ECP-U01", "Excluded occupations", "Underground mining, explosives manufacture and offshore work are not eligible.",
             {"category": "eligibility", "field": "occupations", "op": "none_in", "value": ["mining_underground", "explosives", "offshore"], "else": "decline"}),
            ("ECP-U02", "Large employers", "Risks with more than 500 employees require referral.",
             {"category": "referral", "field": "employee_count", "op": "<=", "value": 500, "else": "refer"}),
            ("ECP-U03", "Wage adjustment", "Premium is provisional on estimated wages and adjusted on actual wages declared at expiry.",
             {"category": "pricing", "then": "adjust_on_actual_wages"}),
            ("ECP-U04", "Minimum premium", "The minimum annual premium is ₹2,500.",
             {"category": "pricing", "field": "net_premium", "op": "min", "value": EC_MIN, "else": "apply_minimum"}),
            ("ECP-U05", "Contractors' employees", "Where contractors are engaged, extension ECP-E03 must be attached.",
             {"category": "forms", "field": "uses_contractors", "op": "==", "value": True, "then": "require_form", "form_code": "ECP-E03"}),
            ("ECP-U06", "Medical extension limit", "Medical expenses extension limits above ₹1 lakh per employee are not offered.",
             {"category": "limits", "field": "medical_limit", "op": "<=", "value": 100000, "else": "decline"}),
            ("ECP-U07", "Construction site list", "Class EC07 risks must declare the list of sites covered.",
             {"category": "underwriting", "field": "class_codes", "op": "contains", "value": "EC07", "then": "require_site_list"}),
            ("ECP-U08", "Underwriting discount", "Discount may not exceed 25% of the tariff-derived premium.",
             {"category": "pricing", "field": "discount", "op": "<=", "value": 0.25, "else": "refer"}),
        ],
        "rates": [
            ("ECP-R01", "Rates per Mille of Wages by Occupation Class", True, rt_ec_rates),
            ("ECP-R02", "Medical Expenses Extension Loadings", False, rt_ec_medical),
            ("ECP-R03", "Extension Loadings", False, rt_ec_ext),
            ("ECP-R04", "Short-Period Cancellation Scale", False, rt_short_period),
        ],
        "guidelines": [
            ("ECP-G01", "Employees' Compensation Claims Handling Guideline",
             "Register the claim on intimation, obtain the employer's report and medical records, and settle or "
             "reject within 30 days of the last document. Delayed payments carry interest at bank rate plus 2%.",
             {"settlement_days": 30, "delay_interest": "bank_rate+2%"}),
        ],
    },
    {
        "code": "SYN-CGL", "name": "Commercial General Liability - Occurrence (synthetic)", "lob": "liability",
        "forms": [
            ("CGL-W01", "Commercial General Liability Policy Wording - Occurrence", "wording", True, True,
             "Covers legal liability for third-party bodily injury and property damage arising from the insured's "
             "premises, operations and products, on an occurrence basis, subject to AOA and AOY limits."),
            ("CGL-S01", "Policy Schedule - Commercial General Liability", "schedule", True, False,
             "Shows the insured, business, turnover, AOA and AOY limits, jurisdiction, deductible, premium, with "
             "GST and stamp duty shown separately."),
            ("CGL-C01", "Customer Information Sheet - Commercial General Liability", "cis", True, False, CIS_SUMMARY),
            ("CGL-E01", "Products Liability Exclusion", "endorsement", False, False,
             "Excludes liability arising from products sold, supplied or manufactured by the insured."),
            ("CGL-E02", "Sudden and Accidental Pollution Extension", "endorsement", False, False,
             "Covers pollution liability only where the discharge is sudden, accidental and unintended."),
            ("CGL-E03", "Additional Insured - Principal / Landlord", "endorsement", False, False,
             "Adds a principal or landlord as an insured for liability arising from the insured's operations."),
            ("CGL-E04", "Cross Liability Clause", "endorsement", False, False,
             "Applies cover to each insured as if a separate policy had been issued to each."),
            ("CGL-E05", "Worldwide Jurisdiction Extension (excluding USA and Canada)", "endorsement", False, False,
             "Extends jurisdiction to courts outside India, other than those of the USA and Canada."),
        ],
        "rules": [
            ("CGL-U01", "Turnover referral", "Risks with annual turnover above ₹100 crore require referral.",
             {"category": "referral", "field": "annual_turnover", "op": "<=", "value": 1000000000, "else": "refer"}),
            ("CGL-U02", "Excluded classes", "Fireworks, arms and ammunition, and aviation risks are not eligible.",
             {"category": "eligibility", "field": "business", "op": "none_in", "value": ["fireworks", "arms", "aviation"], "else": "decline"}),
            ("CGL-U03", "AOA:AOY ratio", "The any-one-accident to any-one-year limit ratio may not exceed 1:3.",
             {"category": "limits", "field": "aoa_aoy_ratio", "op": "in", "value": list(CG_RATIO), "else": "decline"}),
            ("CGL-U04", "Worldwide jurisdiction",
             "Jurisdiction outside India requires referral and extension CGL-E05; USA and Canada are never offered.",
             {"category": "forms", "field": "jurisdiction", "op": "==", "value": "worldwide_excl_usa_canada", "then": "require_form_and_refer", "form_code": "CGL-E05"}),
            ("CGL-U05", "Pollution", "Only sudden and accidental pollution may be covered (CGL-E02); gradual pollution is excluded.",
             {"category": "forms", "field": "pollution_cover", "op": "in", "value": [None, "sudden_accidental"], "else": "decline"}),
            ("CGL-U06", "Products exclusion for non-manufacturers",
             "Non-manufacturing classes must attach the products liability exclusion CGL-E01.",
             {"category": "forms", "field": "class_code", "op": "not_in", "value": sorted(CG_MANUFACTURING), "then": "require_form", "form_code": "CGL-E01"}),
            ("CGL-U07", "Minimum premium by class", "Premium may not be less than the class minimum in CGL-R01.",
             {"category": "pricing", "field": "net_premium", "op": "min", "value_from_table": "CGL-R01", "else": "apply_minimum"}),
            ("CGL-U08", "Underwriting discount", "Discount may not exceed 30% of the rated premium.",
             {"category": "pricing", "field": "discount", "op": "<=", "value": 0.30, "else": "refer"}),
            ("CGL-U09", "Years in business", "Businesses with fewer than 2 years of operation require referral.",
             {"category": "referral", "field": "years_in_business", "op": ">=", "value": 2, "else": "refer"}),
            ("CGL-U10", "Prior loss ratio", "A three-year loss ratio above 65% requires referral.",
             {"category": "referral", "field": "loss_ratio_3yr", "op": "<=", "value": 0.65, "else": "refer"}),
        ],
        "rates": [
            ("CGL-R01", "Base Rates and Minimum Premium by Class", True, rt_cg_base),
            ("CGL-R02", "Limit of Indemnity Factors", False, rt_cg_limits),
            ("CGL-R03", "Turnover Band Factors", False, rt_cg_turnover),
            ("CGL-R04", "AOA:AOY Ratio and Jurisdiction Factors", False, rt_cg_ratio_juris),
            ("CGL-R05", "Deductible Discounts", False, rt_cg_ded),
            ("CGL-R06", "Extension Charges", False, rt_cg_ext),
            ("CGL-R07", "Short-Period Cancellation Scale", False, rt_short_period),
        ],
        "guidelines": [
            ("CGL-G01", "Liability Claims Handling Guideline",
             "Appoint a surveyor or loss assessor within 72 hours of intimation where required; report within 21 days. "
             "Settle or reject within 30 days of the report or last document.",
             {"survey_appointment_hours": 72, "survey_report_days": 21, "settlement_days": 30}),
            ("CGL-G02", "Grievance Redressal Procedure - Liability",
             "Acknowledge every grievance within 3 working days. Resolve within 15 days of receipt.",
             {"acknowledge_days": 3, "resolve_days": 15}),
        ],
    },
]
PRODUCT_BY_CODE = {p["code"]: p for p in PRODUCTS}

NAME_A = ["Sahyadri", "Kaveri", "Narmada", "Vindhya", "Deccan", "Konkan", "Nilgiri", "Godavari", "Malabar",
          "Aravali", "Tapti", "Satpura", "Kalinga", "Pragati", "Navjeevan", "Unnati", "Lakshya", "Shivalik",
          "Sarvodaya", "Annapurna", "Chambal", "Mahanadi", "Coromandel", "Saurashtra", "Doaba", "Ganga Sagar"]
CVP_INDUSTRY = ["Roadlines", "Transport Co.", "Logistics", "Carriers", "Freight Movers", "Goods Transport"]
OWNER_SUFFIX = {"individual": "", "firm": " & Co.", "body_corporate": " Pvt. Ltd."}
COMPANY_SUFFIX = [" Pvt. Ltd.", " LLP", " Industries Pvt. Ltd.", " & Co.", " Enterprises"]


# =====================================================================
# Fictitious regulator, regulations and requirements
# requirements: (key, section, snapshot_key, page, text, supersedes_key, is_current)
# =====================================================================
FICT = "[FICTITIOUS TEXT FOR TESTING] "
REG_SITE = "https://regulator.example.invalid"
REGULATOR = {"code": "SYN-IRA", "name": "Synthetic Insurance Regulatory Authority (FICTITIOUS)", "website": REG_SITE}

REGULATIONS = [
    {
        "key": "PPI", "citation": "SYN-IRA/REG/2025/03", "doc_type": "regulations",
        "title": "SYN-IRA (Protection of Policyholders' Interests) Regulations, 2025 [FICTITIOUS]",
        "published": dt.date(2025, 3, 15), "effective": dt.date(2025, 4, 1),
        "url": f"{REG_SITE}/regulations/2025/ppi-regulations.pdf",
        "snapshots": [("original", dt.datetime(2025, 4, 2, 10, 15, tzinfo=IST)),
                      ("amended_2026", dt.datetime(2026, 2, 3, 9, 40, tzinfo=IST))],
        "requirements": [
            ("free_look", "Regulation 6(1)", "original", 4,
             "Every policyholder of a general insurance policy with a term of one year or more, other than a motor "
             "insurance policy, shall have a free-look period of fifteen days from the date of receipt of the policy "
             "document to review its terms and conditions and to return it if they are not acceptable. On such "
             "return, the insurer shall refund the premium within seven days, after deducting only the "
             "proportionate risk premium for the period on cover and the stamp duty charges.", None, True),
            ("cis", "Regulation 8(2)", "original", 5,
             "The insurer shall provide, along with every policy document, a Customer Information Sheet in the "
             "specified format setting out in simple language the scope of cover, the major exclusions, the sum "
             "insured or limit of indemnity, the deductibles, the free-look period where applicable, the procedure "
             "for making a claim and the contact details for grievance redressal.", None, True),
            ("premium_disclosure", "Regulation 8(4)", "original", 5,
             "The policy schedule shall state the premium payable separately for each section of cover, and shall "
             "show separately the goods and services tax and the stamp duty, if any, charged on the policy.", None, True),
            ("grievance_ack", "Regulation 11(1)", "original", 7,
             "The insurer shall acknowledge every grievance within three days of its receipt, stating the name and "
             "designation of the officer who will deal with it.", None, True),
            ("grievance_resolve_v1", "Regulation 11(3)", "original", 7,
             "The insurer shall resolve every grievance within fifteen days of its receipt.", None, False),
            ("grievance_resolve", "Regulation 11(3)", "amended_2026", 7,
             "The insurer shall resolve every grievance within fourteen days of its receipt and, where the "
             "grievance is rejected in whole or in part, shall inform the complainant of the reasons together with "
             "the details of the further escalation available.", "grievance_resolve_v1", True),
            ("survey", "Regulation 14(2)", "original", 9,
             "Where a survey is required, the insurer shall appoint a surveyor within seventy-two hours of the "
             "intimation of the claim, and the surveyor shall submit the report within fifteen days of appointment.", None, True),
            ("claim_settlement", "Regulation 14(5)", "original", 9,
             "The insurer shall settle or reject a claim within thirty days of receipt of the survey report or the "
             "last necessary document, whichever is later. Where payment is delayed beyond this period, the insurer "
             "shall pay interest at a rate of two per cent above the bank rate for the period of delay.", None, True),
            ("cancellation", "Regulation 17(1)", "original", 11,
             "Where the policyholder cancels a policy, the insurer shall refund the premium on the basis of the "
             "short-period scale, and such scale shall be stated in the policy wording or the policy schedule.", None, True),
        ],
    },
    {
        "key": "PF", "citation": "SYN-IRA/PFD/CIR/2025/41", "doc_type": "master_circular",
        "title": "Master Circular on Product Filing for General Insurance Products [FICTITIOUS]",
        "published": dt.date(2025, 6, 10), "effective": dt.date(2025, 7, 1),
        "url": f"{REG_SITE}/circulars/2025/product-filing-master-circular.pdf",
        "snapshots": [("original", dt.datetime(2025, 6, 12, 14, 5, tzinfo=IST))],
        "requirements": [
            ("product_filing", "Para 4.1", "original", 3,
             "No insurer shall offer a general insurance product, or revise the premium rates, terms or conditions "
             "of a product already offered, unless the product has been filed with the Authority under the "
             "use-and-file procedure and the filing is recorded in the product register maintained by the "
             "insurer's Product Management Committee. A revision of base premium rates exceeding fifteen per cent, "
             "upwards or downwards, within a financial year shall require a fresh filing before use.", None, True),
        ],
    },
    {
        "key": "MOT", "citation": "SYN-IRA/NL/CIR/MOT/2025/77", "doc_type": "master_circular",
        "title": "Master Circular on Motor Insurance [FICTITIOUS]",
        "published": dt.date(2025, 8, 1), "effective": dt.date(2025, 9, 1),
        "url": f"{REG_SITE}/circulars/2025/motor-master-circular.pdf",
        "snapshots": [("original", dt.datetime(2025, 8, 4, 11, 20, tzinfo=IST))],
        "requirements": [
            ("motor_tp_certificate", "Para 3.2", "original", 6,
             "Every insurer issuing a motor insurance policy shall issue a certificate of insurance in the specified "
             "form stating the registration details of the vehicle, the period of cover and the third-party "
             "liability cover required by law, and no policy shall be issued that excludes such third-party "
             "liability cover.", None, True),
        ],
    },
]

# (requirement key, product, artifact code, AI confidence, decision, comment)
MAPPINGS = [
    ("free_look",            "SYN-ECP", "ECP-C01", 0.880, None, None),
    ("free_look",            "SYN-CGL", "CGL-C01", 0.860, None, None),
    ("free_look",            "SYN-CVP", "CVP-W01", 0.610, "rejected",
     "Regulation 6(1) excludes motor insurance policies from the free-look period, so the commercial vehicle "
     "wording does not need to provide one."),
    ("cis",                  "SYN-CVP", "CVP-C01", 0.930, None, None),
    ("cis",                  "SYN-ECP", "ECP-C01", 0.920, None, None),
    ("cis",                  "SYN-CGL", "CGL-C01", 0.940, "approved",
     "CGL-C01 covers every item listed: scope, exclusions, limits, deductibles, free-look, claims procedure "
     "and grievance contacts."),
    ("premium_disclosure",   "SYN-CVP", "CVP-S01", 0.810, None, None),
    ("premium_disclosure",   "SYN-CGL", "CGL-S01", 0.790, None, None),
    ("grievance_ack",        "SYN-CVP", "CVP-G02", 0.840, None, None),
    ("grievance_resolve",    "SYN-CVP", "CVP-G02", 0.830, None, None),
    ("grievance_resolve",    "SYN-CGL", "CGL-G02", 0.720, None, None),
    ("survey",               "SYN-CVP", "CVP-G01", 0.870, None, None),
    ("survey",               "SYN-CGL", "CGL-G01", 0.680, None, None),
    ("claim_settlement",     "SYN-CVP", "CVP-G01", 0.850, None, None),
    ("claim_settlement",     "SYN-ECP", "ECP-G01", 0.820, None, None),
    ("cancellation",         "SYN-CVP", "CVP-R06", 0.740, None, None),
    ("cancellation",         "SYN-ECP", "ECP-W01", 0.660, None, None),
    ("product_filing",       "SYN-CGL", "CGL-R01", 0.710, None, None),
    ("motor_tp_certificate", "SYN-CVP", "CVP-S01", 0.910, None, None),
    ("motor_tp_certificate", "SYN-CVP", "CVP-U04", 0.770, None, None),
]

# Earlier approved AI suggestions that later changes made stale (change impact examples).
# (requirement key, product, artifact code, artifact version, AI confidence, reviewer, reviewed on, comment)
HISTORY_MAPPINGS = [
    # on the superseded 11(3) wording ("fifteen days")
    ("grievance_resolve_v1", "SYN-CVP", "CVP-G02", 1, 0.880, "b", dt.date(2025, 6, 10),
     "CVP-G02 sets a 15-day resolution target for motor grievances."),
    ("grievance_resolve_v1", "SYN-CGL", "CGL-G02", 1, 0.790, "a", dt.date(2025, 6, 10),
     "CGL-G02 sets a 15-day resolution target for liability grievances."),
    ("grievance_resolve_v1", "SYN-ECP", "ECP-W01", 1, 0.640, "b", dt.date(2025, 6, 12),
     "The grievance condition of ECP-W01 (04/2024) promises resolution within 15 days."),
    # on artifact versions that have a newer version
    ("product_filing",       "SYN-CVP", "CVP-R06", 1, 0.700, "a", dt.date(2025, 9, 15),
     "The short-period scale was filed with the product."),
    ("cancellation",         "SYN-CVP", "CVP-W01", 1, 0.720, "b", dt.date(2025, 6, 20),
     "The cancellation condition of CVP-W01 (04/2024) refers to the short-period scale."),
    ("cancellation",         "SYN-ECP", "ECP-W01", 1, 0.700, "a", dt.date(2025, 6, 20),
     "The cancellation condition of ECP-W01 (04/2024) refers to the short-period scale."),
    ("product_filing",       "SYN-CVP", "CVP-R01", 1, 0.780, "a", dt.date(2025, 9, 15),
     "The own damage rate table was filed with the product."),
    ("product_filing",       "SYN-CVP", "CVP-R01", 2, 0.810, "b", dt.date(2026, 4, 6),
     "The revised own damage rate table (04/2026) was filed before use."),
]


# =====================================================================
# Generation
# =====================================================================
class Universe:
    def __init__(self, seed, as_of):
        self.rng = random.Random(seed)
        self.as_of = as_of
        self.lines = []
        self.artifacts = {}   # (product_code, artifact_code) -> [(version, start, end, id, attributes)]
        self.requirements = {}  # key -> id
        self.catalogue = []     # every artifact row as data (for the AI service's test fixture; not written to SQL)
        self.counts = {}
        self.seed_user = uid("user", SEED_USER_EMAIL)
        self.reviewer = uid("user", REVIEWER_EMAIL)

    def emit(self, s):
        self.lines.append(s)

    def count(self, key, n=1):
        self.counts[key] = self.counts.get(key, 0) + n

    def valid(self, product, code, on):
        for ver, start, end, aid, attrs in self.artifacts[(product, code)]:
            if start <= on and (end is None or on < end):
                return aid, attrs
        raise ValueError(f"no version of {code} in force on {on}")

    def version_of(self, product, code, on):
        for ver, start, end, _, _ in self.artifacts[(product, code)]:
            if start <= on and (end is None or on < end):
                return ver

    def name(self, industry, suffix=None):
        return f"{self.rng.choice(NAME_A)} {industry}{self.rng.choice(COMPANY_SUFFIX) if suffix is None else suffix}"

    # ---------------- users ----------------
    def build_users(self):
        self.emit("-- ---------------- synthetic users (people log in with the DEMO password; see generate_synthetic.py) "
                  "----------------")
        for u, email, name, role in [(self.seed_user, SEED_USER_EMAIL, "Synthetic data seeder", "admin"),
                                     (self.reviewer, REVIEWER_EMAIL, "Synthetic Reviewer A", "reviewer")]:
            self.emit("INSERT INTO app_user (id, email, display_name, role, password_hash, is_synthetic) VALUES "
                      f"({q(u)}, {q(email)}, {q(name)}, {q(role)}, {q(DEMO_PASSWORD_HASH)}, true);")
            self.count("users")
        for email, name, role, active in EXTRA_USERS:
            password = "NULL" if role == "service" else q(DEMO_PASSWORD_HASH)   # a service account has no password
            self.emit("INSERT INTO app_user (id, email, display_name, role, is_active, password_hash, is_synthetic) "
                      f"VALUES ({q(uid('user', email))}, {q(email)}, {q(name)}, {q(role)}, {str(active).lower()}, "
                      f"{password}, true);")
            self.count("users")
        self.emit("-- the synthetic AI service's DEMO API key (only its id and the SHA-256 of the secret are stored)")
        self.emit("INSERT INTO service_api_key (id, user_id, key_id, key_hash, label, is_synthetic) VALUES "
                  f"({q(uid('api_key', DEMO_API_KEY_ID))}, {q(uid('user', AI_SERVICE_EMAIL))}, {q(DEMO_API_KEY_ID)}, "
                  f"{q(DEMO_API_KEY_HASH)}, 'Synthetic demo key', true);")
        self.counts["api_keys"] = 1

    # ---------------- catalogue ----------------
    def build_catalogue(self):
        self.emit("\n-- ---------------- products ----------------")
        for p in PRODUCTS:
            p["id"] = uid("product", p["code"])
            self.emit(f"INSERT INTO product (id, code, name, line_of_business, jurisdiction, is_synthetic) VALUES "
                      f"({q(p['id'])}, {q(p['code'])}, {q(p['name'])}, {q(p['lob'])}, 'IN', true);")

        for p in PRODUCTS:
            self.emit(f"\n-- ---------------- {p['name']}: artifacts ----------------")
            rows = []
            for code, title, kind, mandatory, versioned, summary in p["forms"]:
                for ver, start, end in versions(versioned):
                    edition = start.strftime("%m/%Y")
                    body = f"SYNTHETIC SAMPLE FORM - NOT A REAL INSURANCE FORM. {code} {title} (edition {edition}). {summary}"
                    if ver == 2:
                        body += (" This edition adds the short-period cancellation scale to the conditions and "
                                 "revises the claims procedure.")
                    attrs = {"form_kind": kind, "mandatory": mandatory, "edition": edition}
                    rows.append((code, ver, "form", f"{title} ({edition})", body, start, end, attrs))
            for code, title, text, logic in p["rules"]:
                rows.append((code, 1, "rule", title, text, V1_START, None, {"rule_code": code, **logic}))
            for code, title, versioned, builder in p["rates"]:
                for ver, start, end in versions(versioned):
                    data = builder(ver)
                    body = f"SYNTHETIC RATE TABLE - ILLUSTRATIVE ONLY. {title}. Unit: {data['unit']}."
                    rows.append((code, ver, "rate", title, body, start, end, {"table_code": code, **data}))
            for code, title, text, attrs in p["guidelines"]:
                body = f"SYNTHETIC INTERNAL GUIDELINE. {title}. {text}"
                rows.append((code, 1, "guideline", title, body, V1_START, None, {"guideline_code": code, **attrs}))

            for code, ver, typ, title, body, start, end, attrs in rows:
                aid = uid("artifact", p["code"], code, ver)
                self.artifacts.setdefault((p["code"], code), []).append((ver, start, end, aid, attrs))
                self.catalogue.append({"id": aid, "product": p["code"], "type": typ, "code": code, "version": ver,
                                       "title": title, "body": body, "attributes": attrs,
                                       "effective": start, "expiration": end})
                self.emit("INSERT INTO artifact (id, product_id, type, artifact_code, version, title, body, attributes, "
                          "effective_date, expiration_date, is_synthetic) VALUES "
                          f"({q(aid)}, {q(p['id'])}, {q(typ)}, {q(code)}, {ver}, {q(title)}, {q(body)}, "
                          f"{q(attrs)}, {q(start)}, {q(end)}, true);")
                self.count(typ)

    # ---------------- policies ----------------
    def eff_date(self):
        return self.as_of - dt.timedelta(days=self.rng.randint(0, 364))

    def policy_cvp(self, i):
        rng, P = self.rng, "SYN-CVP"
        eff, state = self.eff_date(), rng.choice(STATES)
        city, zone = rng.choice(CITIES[state])
        band = rng.choices(list(CVP_GVW), weights=[30, 25, 20, 17, 8])[0]
        _, _, tp, (plo, phi) = CVP_GVW[band]
        age = min(15, int(rng.expovariate(1 / 4)))
        price = rng.randint(plo * 10, phi * 10) * 10000
        dep = next(d for lo, hi, d in CVP_IDV_DEP if lo <= age <= hi)
        idv = int(price * (1 - dep) // 100 * 100)
        owner_type = rng.choices(list(OWNER_SUFFIX), weights=[45, 20, 35])[0]
        claim_free = rng.choices(range(6), weights=[20, 15, 15, 15, 10, 25])[0]
        discount = 0.45 if rng.random() < 0.03 else rng.choice(CVP_DISCOUNTS)
        nil_dep = age <= 5 and rng.random() < 0.5
        financed = rng.random() < 0.4
        paid_drivers = rng.choices([0, 1, 2], weights=[20, 65, 15])[0]
        geo = rng.random() < 0.05
        ex = {
            "registration_city": city, "zone": zone, "gvw_band": band, "vehicle_age_years": age,
            "listed_price": price, "idv": idv, "owner_type": owner_type, "claim_free_years": claim_free,
            "od_discount": discount, "nil_depreciation": nil_dep, "financed": financed,
            "paid_drivers": paid_drivers, "geographical_extension": geo, "hazardous_goods": False,
        }
        forms = [f[0] for f in PRODUCT_BY_CODE[P]["forms"] if f[3]]
        if owner_type == "individual": forms.append("CVP-E01")
        if paid_drivers: forms.append("CVP-E02")
        if nil_dep: forms.append("CVP-E03")
        if geo: forms.append("CVP-E04")
        if financed: forms.append("CVP-E05")

        _, od_tbl = self.valid(P, "CVP-R01", eff)
        age_band = next(n for n, lo, hi, _ in CVP_AGE_BANDS if lo <= age <= hi)
        rate = {(r["gvw_band"], r["zone"], r["age_band"]): r["rate_pct"] for r in od_tbl["rows"]}[(band, zone, age_band)]
        od_basic = idv * rate / 100
        nildep = idv * CVP_ADDONS["nil_depreciation_pct_of_idv"] / 100 if nil_dep else 0.0
        ncb = dict(CVP_NCB)[claim_free]
        od = (od_basic * (1 - discount) + nildep) * (1 - ncb)
        min_applied = od < CVP_MIN_OD
        od = max(od, CVP_MIN_OD)
        pa = CVP_ADDONS["pa_owner_driver_15_lakh"] if owner_type == "individual" else 0
        ll = CVP_ADDONS["ll_paid_driver_per_person"] * paid_drivers
        geo_c = CVP_ADDONS["geographical_extension"] if geo else 0
        net = od + tp + pa + ll + geo_c
        ex["rating"] = {"od_rate_pct": rate, "od_basic": r2(od_basic), "nil_depreciation": r2(nildep), "ncb": ncb,
                        "own_damage": r2(od), "third_party": tp, "pa_owner_driver": pa, "ll_paid_driver": ll,
                        "geographical_extension": geo_c, "minimum_applied": min_applied,
                        "rate_table_version": self.version_of(P, "CVP-R01", eff)}
        ex["uw_referrals"] = [c for c, cond in [("CVP-U03", band == "OVER_40000"),
                                                ("CVP-U09", discount > 0.40)] if cond]
        rates = [r[0] for r in PRODUCT_BY_CODE[P]["rates"]]
        insured = self.name(rng.choice(CVP_INDUSTRY), OWNER_SUFFIX[owner_type])
        return P, f"SYN/CVP/{eff.year}/{100001 + i}", insured, state, eff, ex, net, forms + rates

    def policy_ecp(self, i):
        rng, P = self.rng, "SYN-ECP"
        eff, state = self.eff_date(), rng.choice(STATES)
        n_cls = rng.choices([1, 2, 3], weights=[50, 35, 15])[0]
        classes = rng.sample(list(EC_CLASSES), n_cls)
        if n_cls > 1 and "EC01" not in classes and rng.random() < 0.6:
            classes[-1] = "EC01"   # most businesses also have office staff
        wages, employees = [], 0
        for c in classes:
            emp = max(1, int(rng.expovariate(1 / 20)) + 1)
            employees += emp
            annual = emp * EC_CLASSES[c][2] * 12 * rng.uniform(0.85, 1.20)
            wages.append({"class_code": c, "employees": emp, "annual_wages": int(annual // 1000 * 1000)})
        medical = rng.choices([None, "25000", "50000", "100000"], weights=[40, 25, 25, 10])[0]
        occ_disease = rng.random() < 0.2
        contractors = rng.random() < 0.25
        discount = rng.choice([0.0, 0.0, 0.05, 0.10, 0.15, 0.20, 0.25])
        ex = {"wages_by_class": wages, "class_codes": classes, "employee_count": employees,
              "medical_limit": int(medical) if medical else None, "occupational_disease": occ_disease,
              "uses_contractors": contractors, "discount": discount}
        forms = [f[0] for f in PRODUCT_BY_CODE[P]["forms"] if f[3]]
        if medical: forms.append("ECP-E01")
        if occ_disease: forms.append("ECP-E02")
        if contractors: forms.append("ECP-E03")

        _, tbl = self.valid(P, "ECP-R01", eff)
        rate = {r["class_code"]: r["rate_per_mille"] for r in tbl["rows"]}
        base = sum(w["annual_wages"] / 1000 * rate[w["class_code"]] for w in wages)
        loading = (EC_MEDICAL[medical] if medical else 0.0) \
            + (EC_EXT_LOADING["occupational_disease"] if occ_disease else 0.0) \
            + (EC_EXT_LOADING["contractors_employees"] if contractors else 0.0)
        rated = base * (1 + loading) * (1 - discount)
        net = max(float(EC_MIN), rated)
        ex["rating"] = {"base_premium": r2(base), "extension_loading": r3(loading), "minimum_applied": rated < EC_MIN,
                        "rate_table_version": self.version_of(P, "ECP-R01", eff)}
        ex["uw_referrals"] = [c for c, cond in [("ECP-U02", employees > 500)] if cond]
        ex["uw_actions"] = ["ECP-U07:require_site_list"] if "EC07" in classes else []
        rates = [r[0] for r in PRODUCT_BY_CODE[P]["rates"] if r[0] != "ECP-R02" or medical]
        return P, f"SYN/ECP/{eff.year}/{200001 + i}", self.name(EC_INDUSTRY[classes[0]]), state, eff, ex, net, forms + rates

    def policy_cgl(self, i):
        rng, P = self.rng, "SYN-CGL"
        eff, state = self.eff_date(), rng.choice(STATES)
        cls = rng.choice(list(CG_CLASSES))
        turnover = int(10 ** rng.uniform(7.3, 9.0) // 100000 * 100000)   # ~₹2 crore to ~₹100 crore
        aoy = rng.choices(list(CG_LIMITS), weights=[20, 35, 25, 15, 5])[0]
        ratio = rng.choices(list(CG_RATIO), weights=[30, 45, 25])[0]
        juris = "worldwide_excl_usa_canada" if rng.random() < 0.1 else "india"
        ded = rng.choices(list(CG_DED), weights=[45, 30, 15, 10])[0]
        discount = rng.choice([0.0, 0.05, 0.10, 0.15, 0.20, 0.25, 0.30])
        ex = {"class_code": cls, "annual_turnover": turnover, "aoy_limit": aoy, "aoa_aoy_ratio": ratio,
              "jurisdiction": juris, "deductible": int(ded), "discount": discount,
              "years_in_business": rng.randint(0, 1) if rng.random() < 0.05 else rng.randint(2, 45),
              "loss_ratio_3yr": r2(rng.uniform(0.65, 0.80)) if rng.random() < 0.05 else r2(rng.uniform(0.0, 0.65)),
              "pollution_cover": "sudden_accidental" if cls in CG_MANUFACTURING and rng.random() < 0.6 else None}
        forms = [f[0] for f in PRODUCT_BY_CODE[P]["forms"] if f[3]]
        if cls not in CG_MANUFACTURING: forms.append("CGL-E01")
        if ex["pollution_cover"]: forms.append("CGL-E02")
        if rng.random() < 0.3: forms.append("CGL-E03")
        if rng.random() < 0.2: forms.append("CGL-E04")
        if juris != "india": forms.append("CGL-E05")

        _, tbl = self.valid(P, "CGL-R01", eff)
        row = next(r for r in tbl["rows"] if r["class_code"] == cls)
        tfactor = next(f for lo, hi, f in CG_TURNOVER if lo <= turnover < hi)
        base = aoy * row["rate_per_mille"] / 1000 * CG_LIMITS[aoy] * tfactor * CG_RATIO[ratio] * CG_JURIS[juris]
        base *= (1 - CG_DED[ded]) * (1 - discount)
        loading = sum(v for f, (b, v) in CG_EXT.items() if b == "loading" and f in forms)
        flat = sum(v for f, (b, v) in CG_EXT.items() if b == "flat" and f in forms)
        rated = base * (1 + loading) + flat
        net = max(float(row["minimum_premium"]), rated)
        ex["rating"] = {"base_premium": r2(base), "extension_loading": r3(loading), "extension_flat": flat,
                        "minimum_applied": rated < row["minimum_premium"],
                        "rate_table_version": self.version_of(P, "CGL-R01", eff)}
        ex["uw_referrals"] = [c for c, cond in [("CGL-U04", juris != "india"),
                                                ("CGL-U09", ex["years_in_business"] < 2),
                                                ("CGL-U10", ex["loss_ratio_3yr"] > 0.65)] if cond]
        rates = [r[0] for r in PRODUCT_BY_CODE[P]["rates"] if r[0] != "CGL-R06" or loading or flat]
        return P, f"SYN/CGL/{eff.year}/{300001 + i}", self.name(CG_INDUSTRY[cls]), state, eff, ex, net, forms + rates

    def build_policies(self, n):
        makers = [self.policy_cvp, self.policy_ecp, self.policy_cgl]
        self.emit("\n-- ---------------- in-force policies (INR) ----------------")
        links = []
        for i in range(n):
            P, number, insured, state, eff, ex, net, art_codes = makers[i % 3](i // 3)
            net_d, gst_d, stamp_d, total_d = premium_split(net, state)
            ex["rating"].update({"gst_pct": GST_PCT, "stamp_duty_per_1000_illustrative": STAMP_DUTY_PER_1000[state]})
            pol_id = uid("policy", number)
            self.emit("INSERT INTO in_force_policy (id, policy_number, product_id, insured_name, state_code, "
                      "effective_date, expiration_date, status, exposure, net_premium, gst_amount, stamp_duty, "
                      "total_premium, is_synthetic) VALUES "
                      f"({q(pol_id)}, {q(number)}, {q(PRODUCT_BY_CODE[P]['id'])}, {q(insured)}, {q(state)}, "
                      f"{q(eff)}, {q(add_year(eff))}, 'in_force', {q(ex)}, {net_d}, {gst_d}, {stamp_d}, {total_d}, true);")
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

    # ---------------- regulator, regulations, snapshots, requirements ----------------
    def build_regulatory(self):
        self.emit("\n-- ---------------- fictitious regulator and requirements ----------------")
        reg_id = uid("regulator", REGULATOR["code"])
        self.emit("INSERT INTO regulator (id, code, name, jurisdiction, website, is_synthetic) VALUES "
                  f"({q(reg_id)}, {q(REGULATOR['code'])}, {q(REGULATOR['name'])}, 'IN', {q(REGULATOR['website'])}, true);")
        for r in REGULATIONS:
            rid = uid("regulation", r["citation"])
            self.emit("INSERT INTO regulation (id, regulator_id, citation, title, doc_type, published_date, "
                      "effective_date, url, is_synthetic) VALUES "
                      f"({q(rid)}, {q(reg_id)}, {q(r['citation'])}, {q(r['title'])}, {q(r['doc_type'])}, "
                      f"{q(r['published'])}, {q(r['effective'])}, {q(r['url'])}, true);")
            self.count("regulations")
            snap = {}
            for skey, retrieved in r["snapshots"]:
                sid = uid("snapshot", r["citation"], skey)
                # hash of a stand-in document: the requirement texts carried by this snapshot
                doc = "\n".join([r["title"], skey] + [FICT + t for _, _, s, _, t, _, _ in r["requirements"] if s == skey])
                sha = hashlib.sha256(doc.encode("utf-8")).hexdigest()
                snap[skey] = (sid, retrieved)
                path = "synthetic/syn-ira/" + r["key"].lower() + "-" + skey + ".pdf"
                self.emit("INSERT INTO source_snapshot (id, regulation_id, url, retrieved_at, http_status, content_type, "
                          "content_sha256, storage_path, is_synthetic) VALUES "
                          f"({q(sid)}, {q(rid)}, {q(r['url'])}, {q(retrieved)}, 200, 'application/pdf', {q(sha)}, "
                          f"{q(path)}, true);")
                self.count("snapshots")
            for key, section, skey, page, text, supersedes, current in r["requirements"]:
                qid = uid("requirement", r["citation"], key)
                self.requirements[key] = qid
                sid, retrieved = snap[skey]
                self.emit("INSERT INTO requirement (id, regulation_id, snapshot_id, section, verbatim_text, source, url, "
                          "retrieval_date, supersedes_id, is_current, is_synthetic) VALUES "
                          f"({q(qid)}, {q(rid)}, {q(sid)}, {q(section)}, {q(FICT + text)}, {q(r['title'])}, "
                          f"{q(r['url'] + f'#page={page}')}, {q(retrieved)}, "
                          f"{q(self.requirements[supersedes]) if supersedes else 'NULL'}, {q(current)}, true);")
                self.count("requirements_current" if current else "requirements_superseded")

    # ---------------- mappings ----------------
    def build_mappings(self):
        self.emit("\n-- ---------------- the AI service's suggestion run (V8) ----------------")
        self.ai_service = uid("user", AI_SERVICE_EMAIL)
        self.run_id = uid("suggestion_run", *SEED_RUN_MODEL)
        total = len(MAPPINGS) + len(HISTORY_MAPPINGS)
        self.emit(f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(self.ai_service)}, true); END $$;")
        self.emit("INSERT INTO suggestion_run (id, created_by, model_name, model_version, submitted, created, skipped, "
                  "skipped_by_reason, is_synthetic, created_at) VALUES "
                  f"({q(self.run_id)}, {q(self.ai_service)}, {q(SEED_RUN_MODEL[0])}, {q(SEED_RUN_MODEL[1])}, "
                  f"{total}, {total}, 0, '{{}}', true, {q(SEED_RUN_AT)});")
        self.counts["suggestion_runs"] = 1
        self.counts["suggestions_flagged"] = len(SUGGESTION_FLAGS)
        self.emit("\n-- ---------------- AI-suggested mappings (pending) ----------------")
        decisions = []
        for req, P, code, conf, decision, comment in MAPPINGS:
            mid = uid("mapping", req, P, code)
            aid, _ = self.valid(P, code, self.as_of)
            ver = self.version_of(P, code, self.as_of)
            self.emit("INSERT INTO mapping (id, requirement_id, artifact_id, status, origin, confidence, created_by, "
                      "suggestion_run_id, rationale, flags, is_synthetic) VALUES "
                      f"({q(mid)}, {q(self.requirements[req])}, {q(aid)}, 'pending', 'ai_suggested', {conf:.3f}, "
                      f"{q(self.ai_service)}, {q(self.run_id)}, {q(rationale(req, code, ver))}, "
                      f"{flags_sql((req, P, code))}, true);")
            if decision:
                decisions.append((mid, decision, comment))
        self.emit("\n-- ---------------- human review decisions (by the synthetic reviewer) ----------------")
        self.emit(f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(self.reviewer)}, true); END $$;")
        for mid, decision, comment in decisions:
            self.emit(f"UPDATE mapping SET status = {q(decision)}, reviewer_id = {q(self.reviewer)}, "
                      f"reviewed_at = {q(REVIEWED_AT)}, comment = {q(comment)} WHERE id = {q(mid)};")
        self.emit(f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(self.seed_user)}, true); END $$;")
        self.counts["mappings"] = len(MAPPINGS)
        self.counts["mappings_decided"] = len(decisions)
        self.build_history_mappings()

    def build_history_mappings(self):
        self.emit("\n-- ---------------- earlier approved mappings, made stale by later changes (change impact) ----------------")
        reviewers = {"a": self.reviewer, "b": uid("user", "reviewer.b@regbridge.local")}
        for req, P, code, ver, conf, reviewer, day, comment in HISTORY_MAPPINGS:
            mid = uid("mapping", req, P, code, f"v{ver}")
            aid = next(a for v, _, _, a, _ in self.artifacts[(P, code)] if v == ver)
            reviewed_at = dt.datetime.combine(day, dt.time(11, 0), tzinfo=IST)
            self.emit(f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(self.ai_service)}, true); END $$;")
            self.emit("INSERT INTO mapping (id, requirement_id, artifact_id, status, origin, confidence, created_by, "
                      "suggestion_run_id, rationale, is_synthetic) VALUES "
                      f"({q(mid)}, {q(self.requirements[req])}, {q(aid)}, 'pending', 'ai_suggested', {conf:.3f}, "
                      f"{q(self.ai_service)}, {q(self.run_id)}, {q(rationale(req, code, ver))}, true);")
            self.emit(f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(reviewers[reviewer])}, true); END $$;")
            self.emit(f"UPDATE mapping SET status = 'approved', reviewer_id = {q(reviewers[reviewer])}, "
                      f"reviewed_at = {q(reviewed_at)}, comment = {q(comment)} WHERE id = {q(mid)};")
        self.emit(f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(self.seed_user)}, true); END $$;")
        self.counts["mappings_history_approved"] = len(HISTORY_MAPPINGS)

    # ---------------- applicability decisions (V5) ----------------
    def build_applicability(self):
        self.emit("\n-- ---------------- applicability decisions (proposed by one reviewer, confirmed by the other) ----------------")
        reviewers = {"a": self.reviewer, "b": uid("user", "reviewer.b@regbridge.local")}
        for req, product_code, proposer, confirmer, reason in APPLICABILITY:
            did = uid("applicability", req, product_code)
            # the audit log must name the real actor of each step
            self.emit(f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(reviewers[proposer])}, true); END $$;")
            self.emit("INSERT INTO applicability_decision (id, requirement_id, product_id, kind, reason, created_by, "
                      "is_synthetic) VALUES "
                      f"({q(did)}, {q(self.requirements[req])}, {q(uid('product', product_code))}, 'not_applicable', "
                      f"{q(reason)}, {q(reviewers[proposer])}, true);")
            self.emit(f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(reviewers[confirmer])}, true); END $$;")
            self.emit(f"UPDATE applicability_decision SET status = 'confirmed', reviewer_id = {q(reviewers[confirmer])}, "
                      f"reviewed_at = {q(APPLICABILITY_DECIDED_AT)} WHERE id = {q(did)};")
        self.emit(f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(self.seed_user)}, true); END $$;")
        self.counts["applicability_confirmed"] = len(APPLICABILITY)


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--policies", type=int, default=300, help="number of in-force policies (100-500 recommended)")
    ap.add_argument("--seed", type=int, default=42)
    ap.add_argument("--as-of", default="2026-09-25", help="policies are in force on this date (YYYY-MM-DD)")
    ap.add_argument("--out", default=os.path.join(here, "seed-data.sql"), help="default: seed-data.sql next to this script")
    ap.add_argument("--learning-demo", action="store_true",
                    help="instead write learning-demo.json: the larger SYNTHETIC world with known answers for the AI "
                         "service's offline simulation (never loaded into a database)")
    a = ap.parse_args()
    if a.learning_demo:
        sys.dont_write_bytecode = True   # no __pycache__ next to the generator
        sys.path.insert(0, here)
        import learning_demo
        # learning-demo.json: the simulation's world; learning-demo-gold.json: the same + D5 / D6 (several right
        # artifacts per duty, near-copies), for the gold ranking metrics (regbridge-ai evaluate --gold)
        for name, world in (("learning-demo.json", learning_demo.build(seed=7)),
                            ("learning-demo-gold.json", learning_demo.build(seed=7, multi=True))):
            out = os.path.join(here, name)
            with open(out, "w", encoding="utf-8", newline="\n") as f:
                json.dump(world, f, indent=1, ensure_ascii=True)
                f.write("\n")
            print(f"wrote {out}: {len(world['products'])} products, {len(world['requirements'])} requirements, "
                  f"{len(world['artifacts'])} artifacts, {len(world['answers'])} answers, "
                  f"{len(world['notApplicable'])} not-applicable cells")
        return
    as_of = dt.date.fromisoformat(a.as_of)

    u = Universe(a.seed, as_of)
    u.build_users()
    u.build_catalogue()
    u.build_policies(a.policies)
    u.build_regulatory()
    u.build_mappings()
    u.build_applicability()

    header = [
        "-- =====================================================================",
        "-- RegBridge synthetic test universe - Indian general insurance (generated - do not edit by hand)",
        f"-- generator: generate_synthetic.py --policies {a.policies} --seed {a.seed} --as-of {a.as_of}",
        f"-- contents : {u.counts}",
        "-- ALL DATA IS FICTITIOUS (regulator, requirement text, rates, names). Amounts in INR.",
        "-- Load into regbridge_dev only. Remove with 900_remove_synthetic.sql.",
        "-- =====================================================================",
        "\\set ON_ERROR_STOP on",
        "\\encoding UTF8",
        "BEGIN;",
        "DO $$ BEGIN",
        "  IF EXISTS (SELECT 1 FROM product WHERE is_synthetic)",
        "     OR EXISTS (SELECT 1 FROM regulator WHERE is_synthetic)",
        "     OR EXISTS (SELECT 1 FROM app_user WHERE is_synthetic) THEN",
        "    RAISE EXCEPTION 'Synthetic data already loaded - run 900_remove_synthetic.sql first';",
        "  END IF;",
        "END $$;",
        f"DO $$ BEGIN PERFORM set_config('app.user_id', {q(u.seed_user)}, true); END $$;  -- audit rows attributed to the seeder",
        "",
    ]
    with open(a.out, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(header + u.lines + ["", "COMMIT;", ""]))
    print(f"wrote {a.out}: {u.counts}")


if __name__ == "__main__":
    main()
