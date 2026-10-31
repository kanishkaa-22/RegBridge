/**
 * Every "How to read this page" text in one place: what each page answers, one entry per column, line, badge, colour,
 * filter, sort option and button, a worked example built from the page's first row (with a fixed fallback), what to
 * do there, and related pages. The terms stay (codes, citations, model versions); the guide defines them.
 * Each entry has a short definition (1-2 sentences, shown when hovering, focusing or tapping the term: Term and
 * HelpHeader) and the full text (shown in the side drawer). guides.test.tsx fails when a page has no guide, or a
 * column header or badge has no entry.
 */
import type { components } from "../api/schema";
import { formatDate } from "../app/format";

type MappingItem = components["schemas"]["MappingQueueItem"];
type CoverageCell = components["schemas"]["CoverageCell"];
type ImpactItem = components["schemas"]["ImpactItem"];
type UserItem = components["schemas"]["UserAdminItem"];
type RunSummary = components["schemas"]["SuggestionRunSummary"];
type RequirementItem = components["schemas"]["RequirementListItem"];
type RequirementDetail = components["schemas"]["RequirementDetail"];
type ImportListItem = components["schemas"]["ImportBatchListItem"];
type ImportBatch = components["schemas"]["ImportBatchDetail"];

export type EntryKind =
  | "column" | "line" | "badge" | "colour" | "icon" | "filter" | "sort" | "button" | "field" | "section" | "metric";

export interface GuideEntry {
  /** The label as it appears on the page (a column header is looked up by exactly this text). */
  term: string;
  kind: EntryKind;
  /** 1-2 sentences, for the hover / focus / tap definition. */
  short: string;
  /** The full explanation, in the drawer. */
  text: string;
}

export interface PageGuide {
  title: string;
  /** One sentence. */
  answers: string;
  entries: GuideEntry[];
  /** "What to do here": actions and the rules that apply to them. */
  todo: string[];
  related: { to: string; label: string }[];
  /** A fixed example, used when the page has no rows. */
  fallbackExample: string;
}

type Definition = Pick<GuideEntry, "short" | "text">;

// ---------------- the four rules, stated exactly once (guides.test.tsx checks where they appear) ----------------

export const RULES = {
  covered: "Covered requires an approved mapping to an artifact in force on the as-of date.",
  notApplicable: "Not applicable requires a proposer and a different confirmer: one reviewer proposes it with a reason, another reviewer confirms it.",
  carryForward: "Carry forward creates a pending suggestion, never an approval: another reviewer still decides it.",
  approved: "Approved means the artifact addresses AND complies with the requirement, so conflicting artifacts are rejected.",
} as const;

// ---------------- shared definitions (used on several pages) ----------------

/** A requirement's context (V15): shown above its text on every page that shows the text. */
const CONTEXT: Definition = {
  short: "The words printed around the requirement that it needs to be understood; not part of its text.",
  text:
    "A list item such as \"extent of insurance cover.\" means little alone. Its context is what the document prints " +
    "around it, each piece labelled with where it comes from: the chapter's title, the paragraph's heading " +
    "(\"Para 3 heading: Prospectus\"), a cross-reference in that heading (\"Para 3 refers to: refer Regulation 9 (c) of " +
    "the Regulations\") and the lead-in the item completes (\"Para 3 lead-in: Minimum Information to be given to " +
    "customers at the time of sale:\"). Every piece is checked word for word against the document when imported, " +
    "and the AI uses it to understand the requirement; but only the verbatim text is the requirement, and only the " +
    "verbatim text is compared with artifacts for conflicting figures.",
};

const CITATION: Definition = {
  short: "The regulator's reference number for the regulation or circular, for example SYN-IRA/NL/CIR/MOT/2025/77.",
  text:
    "The regulator's reference number, read part by part between the slashes: the issuer (SYN-IRA, a fictitious " +
    "regulator standing in for IRDAI), then codes for the department, document type and subject where present " +
    "(REG = regulations, CIR = circular, NL = non-life, PFD = product filing, MOT = motor), then the year and the " +
    "serial number. SYN-IRA/NL/CIR/MOT/2025/77 is circular no. 77 of 2025 on motor insurance from the non-life department.",
};

const SECTION = "The section of the regulation the requirement comes from, e.g. Regulation 11(3) or Para 4.1.";

const ARTIFACT_CODE: Definition = {
  short: "The insurer's artifact as code and version: CGL-G02 v1 is version 1 of artifact CGL-G02.",
  text:
    "The artifact (an insurer's document or rule) as code and version: CGL-G02 v1 is version 1 of artifact CGL-G02. " +
    "In the demo data the code follows a convention (the insurer chooses its own codes): the product's short code " +
    "(CGL = commercial general liability, CVP = commercial vehicle package policy, ECP = employees' compensation " +
    "policy), then a letter for the kind of artifact (C = customer information sheet, E = extension, G = guideline, " +
    "R = rate, S = policy schedule, U = underwriting rule, W = policy wording) and a number.",
};

const ARTIFACT_TYPE =
  "form (a document the customer receives), rule (an underwriting or claims rule), rate (a premium or rate table), " +
  "guideline (an internal procedure).";

const PRODUCT = "The product code; SYN- marks a fictitious product of the synthetic demo data.";

const CONFIDENCE: Definition = {
  short: "The AI's estimated chance that a reviewer approves this pair. It is a model probability, not a count of decisions.",
  text:
    "The AI's estimate that a reviewer will approve this pair, as a percentage. Once a model has been trained on " +
    "decisions it is calibrated: of all suggestions shown with 80%, about 80 in 100 are approved. A pair near 50% is " +
    "the most uncertain, and the most informative for the AI to learn from. It is a probability from the model, not " +
    "a share of counted decisions.",
};

const MODEL_VERSION: Definition = {
  short: "Which model made the suggestion: version+recipe.text-model.feature-set, for example 0+cold.bge-small.f1 (version 0, untrained cold start).",
  text:
    "Which model made the suggestion. The AI service's versions read version+recipe.text-model.feature-set: in " +
    "0+cold.bge-small.f1, 0 = version number (each trained model counts up), cold = untrained cold-start weights set " +
    "by hand (lr and anchored = trained on reviewers' decisions; anchored keeps the cold start as its starting point), " +
    "bge-small = the text model used to compare meanings (BAAI/bge-small-en-v1.5, run locally), f1 = feature set 1 " +
    "(the measurements the ranking uses). The seed's run is called synthetic-mapper 0.1, a made-up model name.",
};

const FLAGS_TEXT =
  "Warnings from the AI for the reviewer. Conflict (red): figures differ between the requirement and the artifact, " +
  "e.g. 15 days vs 14 days - an artifact that conflicts is rejected. Audit sample (blue): a random 20% of each run, " +
  "used to evaluate the AI - decide these first. Scope (orange): the requirement may not apply here. Exploration " +
  "(purple): below the usual threshold, shown so the AI can learn. Note (grey): anything else, e.g. low_confidence. " +
  "Hover, focus or tap a badge for the full text.";

/** One entry per flag badge type (the badge's label + " flag"); FlagBadges looks them up. */
const FLAG_ENTRIES: GuideEntry[] = [
  {
    term: "Conflict flag", kind: "badge",
    short: "Figures differ between the requirement and the artifact, for example 15 days vs 14 days. An artifact that conflicts is rejected.",
    text: "Red: the AI found a figure (days, an amount, a percentage, a unit) that differs between the requirement and the artifact. The flag names the artifact's value first. Check both texts: if the figures really differ, the artifact does not comply. " + RULES.approved,
  },
  {
    term: "Audit flag", kind: "badge",
    short: "Part of the random 20% sample the AI is evaluated on. Decide every audit item, whatever it looks like.",
    text: "Blue: each run marks a random 20% of its new suggestions as the audit sample. The AI's promotion to a new model is judged only on these decisions, so they must all be decided and not picked selectively; decide them before the rest of the queue.",
  },
  {
    term: "Scope flag", kind: "badge",
    short: "The requirement may not apply to this product, or the artifact may exclude the case.",
    text: "Orange: the AI saw words suggesting an exclusion or a different scope (possible_exclusion, possible_scope). If the requirement does not apply to the product at all, that is an applicability decision, not a rejection. " + RULES.notApplicable,
  },
  {
    term: "Exploration flag", kind: "badge",
    short: "Below the AI's usual threshold, shown on purpose so it can learn from your decision.",
    text: "Purple: about 10% of each run's suggestions are drawn from just below the threshold, weighted towards the most uncertain. Decide them like any other; the AI measures them separately.",
  },
  {
    term: "Note flag", kind: "badge",
    short: "Any other remark from the AI, for example low_confidence.",
    text: "Grey: a remark that is not a conflict, audit, scope or exploration flag. The badge's popup shows the full text.",
  },
];

const MAKER_CHECKER =
  "Maker-checker: nobody approves or rejects a mapping they created; another reviewer must decide it (the buttons " +
  "are disabled on your own mappings and the server refuses it too).";

const APPROVE_MEANING =
  RULES.approved + " If it addresses the requirement but conflicts (e.g. 15 days where 14 are required), reject " +
  "it, so the coverage report shows the gap.";

const REJECT_REASON = "A rejection needs a reason; it goes into the audit trail and into the AI's training data.";

const COVERAGE_COLOURS: GuideEntry[] = [
  {
    term: "Covered", kind: "colour",
    short: RULES.covered,
    text: "Green. " + RULES.covered + " At least one such mapping exists for this requirement and product.",
  },
  {
    term: "Pending review", kind: "colour",
    short: "Nothing approved in force yet, but at least one mapping waits for a decision.",
    text: "Yellow: no approved mapping to an artifact in force, but at least one mapping waits for a reviewer's decision.",
  },
  {
    term: "Uncovered", kind: "colour",
    short: "Nothing approved and nothing pending: a gap. The cell's panel says why.",
    text: "Red: nothing approved and nothing pending. The cell's panel says why: no mapping at all, every mapping rejected, approved only for a version not in force on that date, or approved only for expired versions.",
  },
  {
    term: "Not applicable (n/a)", kind: "colour",
    short: "Confirmed that this requirement does not apply to this product. " + RULES.notApplicable.split(":")[0] + ".",
    text: "Grey hatching. " + RULES.notApplicable + " A confirmed decision wins over any mapping status.",
  },
];

const URGENCY_ENTRIES: GuideEntry[] = [
  {
    term: "Overdue", kind: "badge",
    short: "The change has already happened: the old wording was replaced or the old artifact version expired.",
    text: "The change has already happened (old wording replaced, or the old artifact version expired). The earlier decision is about something no longer in force.",
  },
  {
    term: "Due soon", kind: "badge",
    short: "The old artifact version expires within 90 days.",
    text: "The old artifact version expires within 90 days (the setting regbridge.impact.due-soon-days).",
  },
  {
    term: "Upcoming", kind: "badge",
    short: "The change is further away than 90 days.",
    text: "The newer version takes effect, or the old one expires, more than 90 days from today.",
  },
];

const DECISION_BADGE: GuideEntry = {
  term: "Decision badge", kind: "badge",
  short: "approved (green) or rejected (red). Decisions are final.",
  text: "The reviewer's decision: approved (green) or rejected (red). " + RULES.approved + " Decisions are final; to change one, a new version must be decided.",
};

/** The applicability panel: the requirement detail and the coverage cell dialog show it (ApplicabilityPanel). */
const APPLICABILITY_ENTRIES: GuideEntry[] = [
  { term: "Product", kind: "column", short: "The product the decision is about. SYN- marks a fictitious demo product.", text: "The product this requirement is or isn't applicable to. " + PRODUCT },
  { term: "Applicability", kind: "column", short: "Whether this requirement applies to the product: assumed, proposal pending, or confirmed not applicable.", text: "Every requirement is assumed to apply to every product until two reviewers decide otherwise. " + RULES.notApplicable + " A decision belongs to one wording: new wording is assumed to apply until reassessed." },
  { term: "Applicability badge", kind: "badge", short: "applies (assumed), proposal pending, or not applicable (confirmed).", text: "applies (assumed, blue): nobody has decided otherwise. proposal pending (yellow): a reviewer proposed not applicable; a second reviewer must confirm it. not applicable (grey): confirmed by a second reviewer; it wins over any mapping status in coverage." },
  { term: "Withdrawal pending", kind: "badge", short: "Someone proposed to withdraw the confirmed decision; it still counts until a second reviewer confirms the withdrawal.", text: "A confirmed not-applicable decision can't be changed (decisions are final); withdrawing it is a new record with its own maker-checker. Until a different reviewer confirms the withdrawal, the decision still counts." },
  { term: "Applicability actions", kind: "column", short: "Propose not applicable, confirm or reject a pending record, or withdraw a confirmed decision.", text: "Reviewers only. Propose not applicable (reason required; current wording only). Confirm or reject a pending proposal or withdrawal (never your own: maker-checker; a rejection needs a reason). Withdraw a confirmed decision (reason required; a second reviewer confirms)." },
  { term: "Propose not applicable", kind: "button", short: "Start a not-applicable decision; a second reviewer must confirm it.", text: "Proposes that this wording of the requirement does not apply to the product, with a reason. Nothing changes until a different reviewer confirms it. " + RULES.notApplicable },
  { term: "Confirm", kind: "button", short: "As the second reviewer, make the proposal (or withdrawal) final.", text: "Confirms a pending proposal or withdrawal: never your own (maker-checker), comment optional. A confirmed not-applicable decision makes the coverage cell not applicable." },
  { term: "Reject", kind: "button", short: "As the second reviewer, turn the proposal (or withdrawal) down, with a reason.", text: "Rejects a pending proposal or withdrawal, with a reason (required). The pair can be proposed again later." },
  { term: "Withdraw", kind: "button", short: "Propose to end a confirmed not-applicable decision; a second reviewer must confirm.", text: "Creates a pending withdrawal record (reason required); the decision keeps counting until a different reviewer confirms the withdrawal." },
  { term: "Record", kind: "column", short: "One decision record: a not-applicable proposal or a withdrawal, for one product.", text: "Every applicability record of this requirement, oldest first: not-applicable proposals and withdrawals, whatever became of them. Records are never changed after their decision; a later record (a withdrawal, a new proposal) takes over." },
  { term: "Record status", kind: "column", short: "pending, confirmed or rejected.", text: "pending: waits for a second reviewer. confirmed / rejected: decided, final." },
  { term: "Record status badge", kind: "badge", short: "pending (yellow), confirmed (green) or rejected (red).", text: "pending (yellow), confirmed (green) or rejected (red); decided records are final." },
  { term: "Reason", kind: "column", short: "Why the proposer thinks the requirement does not apply (or why to withdraw).", text: "The proposer's reason, required for every proposal and withdrawal; it goes into the audit trail." },
  { term: "Proposed", kind: "column", short: "Who proposed it and when.", text: "The reviewer who proposed the record and the date (India time)." },
  { term: "Reviewed", kind: "column", short: "Who confirmed or rejected it and when, with their comment.", text: "The second reviewer who confirmed or rejected the record, the date and their comment; - while pending." },
  { term: "History", kind: "button", short: "Every change to this record from the audit log.", text: "Every change to the decision record from the audit log, oldest first, with who and when." },
];

/** The environment marks in the frame of every page (and on the login page); explained in the dashboard's guide. */
export const ENVIRONMENT_TEXT = {
  synthetic: "Synthetic environment: fictitious demo data (regbridge_dev), never real regulation. Its users and logins are separate from the real environment's.",
  real: "Real environment: real IRDAI regulation and insurer documents (regbridge). Its users and logins are separate from the synthetic environment's.",
  switchLink: "Opens the other environment: a separate instance with its own database, users and login. You log in there separately; this session stays as it is.",
  singleOperator: "Single operator: maker-checker stays on. Until a second reviewer exists here, manual mappings and applicability decisions can't be confirmed, and nobody approves what they created themselves. AI suggestions can still be decided.",
};

// ---------------- the pages ----------------

export const PAGE_GUIDES = {
  dashboard: {
    title: "Dashboard",
    answers: "Where does compliance stand today, and what needs attention first?",
    entries: [
      { term: "Environment badge", kind: "badge", short: "SYNTHETIC (orange) or REAL (dark blue): which database this instance works on, read from the database itself.", text: "Every page (and the login page) shows which environment you are in. SYNTHETIC: " + ENVIRONMENT_TEXT.synthetic + " REAL: " + ENVIRONMENT_TEXT.real + " The badge comes from the database's own setting (regbridge.data_kind), and an instance refuses to start on the wrong kind of database." },
      { term: "Switch environment", kind: "button", short: "Opens the other environment (synthetic or real), where you log in separately.", text: ENVIRONMENT_TEXT.switchLink + " The two environments never share a database, users, AI models or API keys." },
      { term: "Single operator", kind: "section", short: "Fewer than two active people can review here, so whatever needs a second reviewer waits.", text: ENVIRONMENT_TEXT.singleOperator + " The banner disappears by itself once a second active reviewer exists." },
      { term: "Review", kind: "section", short: "How many mappings wait for a decision, and how many are in the audit sample.", text: "How many mappings wait for a reviewer's decision, and how many of them are in the AI's audit sample (decide those first)." },
      { term: "Waiting for a decision", kind: "metric", short: "Mappings (AI suggestions and proposals) with status pending.", text: "The number of mappings whose status is pending: AI suggestions, manual proposals and carried-forward proposals that no reviewer has approved or rejected yet." },
      { term: "Audit sample count", kind: "badge", short: "Pending mappings in the AI's random audit sample. Decide these first.", text: "Pending AI suggestions flagged as the random audit sample. The AI is evaluated on exactly these, so they are decided first and all of them." },
      { term: "Coverage", kind: "section", short: "Every current requirement against every product, as of today, by status.", text: "Every current requirement against every product (a cell), as of today, by status. The bar shows the shares: green covered, yellow pending review, red uncovered, grey not applicable. " + RULES.covered },
      { term: "Cells", kind: "metric", short: "One cell per current requirement and product.", text: "The number of requirement x product pairs: every current requirement against every product, whether or not it applies." },
      ...COVERAGE_COLOURS,
      { term: "Contradiction", kind: "metric", short: "Cells confirmed not applicable that still have approved mappings. One of the two decisions needs another look.", text: "Cells where a not-applicable decision was confirmed although approved mappings exist. Either the decision or the mappings are wrong; check both on the coverage page." },
      { term: "Change impacts", kind: "section", short: "Earlier decisions to look at again because a regulation or an artifact changed.", text: "Earlier decisions that need another look because the regulation's wording or the artifact changed, by urgency: overdue (the change has happened), due soon (within 90 days), upcoming, no end date." },
      { term: "Open impacts", kind: "metric", short: "Change impacts with no decision yet on the new version.", text: "Approved mappings and confirmed not-applicable decisions whose requirement wording or artifact version has been replaced, and where nobody has decided the newest version yet." },
      ...URGENCY_ENTRIES,
      { term: "AI suggestions", kind: "section", short: "The AI's suggestions per model version, by their status now.", text: "The AI's suggestions per model version, by their status now, from the suggestion runs' own counts." },
      { term: "Model version", kind: "column", ...MODEL_VERSION },
      { term: "Synthetic run", kind: "badge", short: "Runs on the seed or other synthetic demo data, not on real regulation. Their counts say nothing about accuracy on real IRDAI text.", text: "Every run of this model version was made on synthetic data: the seed data (synthetic-mapper 0.1) or later demo runs on it. The counts show how the workflow behaves, not how accurate the AI is on real regulation." },
      { term: "Pending", kind: "column", short: "Suggestions of this version still waiting for a decision.", text: "Suggestions of this version still waiting for a decision." },
      { term: "Approved", kind: "column", short: "Suggestions of this version a reviewer approved.", text: "Suggestions of this version a reviewer approved. " + RULES.approved },
      { term: "Rejected", kind: "column", short: "Suggestions of this version a reviewer rejected.", text: "Suggestions of this version a reviewer rejected." },
      { term: "Approved of decided", kind: "column", short: "Approved out of approved plus rejected, shown as a percentage with its counts. A first look only.", text: "Approved / (approved + rejected), shown with its counts, e.g. 90% (9 of 10). A first look only: it depends on which suggestions reviewers chose to decide. The AI's real evaluation uses the random audit sample (see AI evidence)." },
      { term: "Median review time", kind: "metric", short: "The typical time a reviewer looked at a mapping before deciding, with how many decisions were timed. Indicative.", text: "The median of the review times: the visible time between opening a mapping's detail page and approving or rejecting it, measured by the reviewer's browser (paused while the tab is hidden). Only decisions made on the detail page are timed (not those from the queue list), and times over an hour are left out. Shown from 10 timed decisions, with their count. Indicative, not tamper-proof: the browser reports it. Compare it with a manual baseline (minutes per requirement without AI) to estimate time saved (docs/limitations-and-next-steps.md)." },
    ],
    todo: [
      "Start with the review queue, audit sample first.",
      "Open the coverage matrix to see which requirements still lack an approved artifact.",
      "Work through overdue change impacts before due-soon ones.",
    ],
    related: [
      { to: "/queue", label: "Review queue" },
      { to: "/coverage", label: "Coverage matrix" },
      { to: "/impacts", label: "Change impacts" },
      { to: "/ai-evidence", label: "AI evidence" },
    ],
    fallbackExample: "Of 30 cells, 2 are covered, 17 wait for review, 8 are uncovered and 3 are not applicable: 8 requirement-product pairs have no approved artifact yet.",
  },

  queue: {
    title: "Review queue",
    answers: "Which proposed requirement-artifact pairs (mappings) wait for a decision, and which have been decided?",
    entries: [
      { term: "Context", kind: "line", ...CONTEXT },
      { term: "Requirement", kind: "column", short: "The regulatory obligation: section, citation and the start of its verbatim text.", text: "The regulatory obligation. First line: the section, a link to the mapping's detail page. Second line: the citation of the regulation. Third line: the start of the requirement's verbatim text (stored exactly as published, never edited)." },
      { term: "Section link", kind: "line", short: "The section of the regulation; opens the mapping's detail page.", text: SECTION + " Click it for the full texts side by side, the AI's reasoning and the history." },
      { term: "Citation line", kind: "line", ...CITATION },
      { term: "Verbatim excerpt", kind: "line", short: "The first words of the requirement, exactly as published.", text: "The first words of the requirement exactly as the regulation states them (the full text is on the detail page)." },
      { term: "Artifact", kind: "column", short: "The insurer's artifact proposed to meet the requirement: code and version, product and type, title.", text: "The insurer's artifact the AI or a reviewer believes meets the requirement. First line: code and version. Second line: product and type. Third line: title." },
      { term: "Code and version", kind: "line", ...ARTIFACT_CODE },
      { term: "Product and type", kind: "line", short: "The product code and the kind of artifact (form, rule, rate or guideline).", text: PRODUCT + " Types: " + ARTIFACT_TYPE },
      { term: "AI", kind: "column", short: "The AI's confidence and model version, or who created the mapping otherwise.", text: "For an AI suggestion: its confidence and the model version that made it. For other mappings: how it was created (manual, carried forward or imported) and by whom." },
      { term: "Confidence", kind: "line", ...CONFIDENCE },
      { term: "Model version", kind: "line", ...MODEL_VERSION },
      { term: "Flags", kind: "column", short: "Warnings from the AI: conflict, audit sample, scope, exploration or a note.", text: FLAGS_TEXT },
      ...FLAG_ENTRIES,
      { term: "Action", kind: "column", short: "Approve or reject. Disabled on mappings you created.", text: "Approve or reject the pending mapping. Disabled on mappings you created (maker-checker), hidden for viewers." },
      { term: "Decision", kind: "column", short: "The decision, who made it and when (India time).", text: "For decided mappings: the decision (approved or rejected), who made it and when (India time)." },
      DECISION_BADGE,
      { term: "Audit sample", kind: "filter", short: "Pending AI suggestions in the random audit sample. Decide all of them first.", text: "Pending AI suggestions in the random 20% audit sample. Decide all of them, whatever they look like: the AI is evaluated on exactly these, so skipping hard ones would bias its evaluation. The queue opens here when it has items." },
      { term: "All pending", kind: "filter", short: "Every mapping waiting for a decision.", text: "Every mapping waiting for a decision." },
      { term: "Pending applicability proposals", kind: "filter", short: "Not-applicable proposals and withdrawals waiting for a second reviewer.", text: "Every pending applicability record (a not-applicable proposal or a withdrawal), oldest first. " + RULES.notApplicable + " Confirm or reject here, or open the requirement (the record is marked there)." },
      { term: "Proposal", kind: "column", short: "What is proposed: not applicable, or withdrawing a confirmed not-applicable decision.", text: "not applicable: this requirement wording does not apply to the product. withdrawal: end a confirmed not-applicable decision." },
      { term: "Proposal badge", kind: "badge", short: "not applicable (grey) or withdrawal (orange).", text: "not applicable (grey): a proposal that the requirement does not apply. withdrawal (orange): a proposal to end a confirmed not-applicable decision." },
      { term: "Product", kind: "column", short: "The product the proposal is about.", text: "The product the proposal is about. " + PRODUCT },
      { term: "Reason", kind: "column", short: "The proposer's reason.", text: "Why the proposer thinks the requirement does not apply (or why the decision should be withdrawn)." },
      { term: "Proposed", kind: "column", short: "Who proposed it and when.", text: "The reviewer who proposed it and the date (India time). You can't decide your own proposals (maker-checker)." },
      { term: "Approved / Rejected", kind: "filter", short: "Decided mappings. Decisions are final.", text: "Decided mappings (decisions are final)." },
      { term: "Counts on the tabs", kind: "badge", short: "How many mappings each tab holds.", text: "How many mappings each tab holds." },
      { term: "Oldest first", kind: "sort", short: "In the order they were proposed.", text: "In the order they were proposed." },
      { term: "Most uncertain first", kind: "sort", short: "Confidence closest to 50% first.", text: "Confidence closest to 50% first: the decisions the AI learns most from." },
      { term: "Highest confidence first", kind: "sort", short: "The AI's strongest suggestions first.", text: "The AI's strongest suggestions first." },
      { term: "Decided most recently", kind: "sort", short: "The latest decisions first.", text: "For the decided tabs: the latest decisions first." },
      { term: "Approve", kind: "button", short: RULES.approved, text: APPROVE_MEANING + " The comment is optional." },
      { term: "Reject", kind: "button", short: "Reject with a reason, for example when the artifact conflicts with the requirement.", text: REJECT_REASON },
    ],
    todo: [
      "Decide the audit sample first, all of it.",
      APPROVE_MEANING,
      REJECT_REASON,
      MAKER_CHECKER,
      "If someone else decided the mapping a moment before you, the dialog says who and when; reload to see it.",
    ],
    related: [
      { to: "/", label: "Dashboard" },
      { to: "/coverage", label: "Coverage matrix" },
      { to: "/ai-evidence", label: "AI evidence" },
    ],
    fallbackExample: "Regulation 11(3) of SYN-IRA/REG/2025/03 is suggested by the AI (model 0+cold.bge-small.f1) to be met by guideline CGL-G02 version 1 of product SYN-CGL, with 72% confidence; it is flagged as a conflict (15 days vs 14 days), so if the figures really differ it should be rejected.",
  },

  mappingDetail: {
    title: "Mapping detail",
    answers: "Does this artifact address the requirement and comply with it, why did the AI suggest it, and who did what with it?",
    entries: [
      { term: "Context", kind: "line", ...CONTEXT },
      { term: "Status badge", kind: "badge", short: "pending (waiting for a decision), approved or rejected (final).", text: "pending (waiting for a decision), approved or rejected (final). " + RULES.approved },
      { term: "Origin badge", kind: "badge", short: "How the mapping was created: ai suggested, manual, carried forward or imported.", text: "ai suggested (by the AI service), manual (proposed by a reviewer), carried forward (an earlier decision proposed again on a newer version; " + RULES.carryForward + ") or imported." },
      { term: "Model and confidence", kind: "line", short: "The model version that made the suggestion and its estimated chance of approval.", text: MODEL_VERSION.text + " " + CONFIDENCE.text },
      { term: "Citation", kind: "line", ...CITATION },
      { term: "Superseded wording", kind: "badge", short: "A newer wording of this section replaced the text shown here.", text: "This requirement text has been replaced by newer wording. A decision on it appears among the change impacts, to be reassessed on the new wording." },
      ...FLAG_ENTRIES,
      { term: "Conflicting figures", kind: "section", short: "Figures that differ between the two texts, marked in yellow in both.", text: "Figures the AI found to differ, from its conflict flags: the artifact's value and the requirement's value, marked in yellow in both texts. If a value is written differently (e.g. fourteen for 14), the number or the word is marked; if it is not found at all, the list says so." },
      { term: "Requirement (verbatim)", kind: "section", short: "The requirement exactly as published, never edited.", text: "The requirement exactly as published, with its citation and section. Superseded wording is marked: a newer wording replaced it." },
      { term: "Artifact", kind: "section", short: "The artifact version proposed, with its full text.", text: ARTIFACT_CODE.text + " Below it: the product, the type and the artifact's text." },
      { term: "Why the AI suggested it", kind: "section", short: "The AI's rationale and its flags.", text: "The AI's rationale (built from the measurements that weighed most) and its flags, each with what it means." },
      { term: "History", kind: "section", short: "Every change to this mapping from the audit log, oldest first.", text: "Every change to this mapping from the audit log, oldest first: what happened, when (India time), by whom, and for later changes the fields that changed (old -> new). The audit log is written by the database itself, so it cannot be skipped." },
      { term: "Approve", kind: "button", short: RULES.approved, text: APPROVE_MEANING },
      { term: "Reject", kind: "button", short: "Reject with a reason, for example when the artifact conflicts with the requirement.", text: REJECT_REASON },
    ],
    todo: [APPROVE_MEANING, REJECT_REASON, MAKER_CHECKER],
    related: [
      { to: "/queue", label: "Review queue" },
      { to: "/impacts", label: "Change impacts" },
    ],
    fallbackExample: "Regulation 11(3) requires grievances to be resolved within fourteen days; guideline CGL-G02 v1 promises 15 days. It addresses the requirement but does not comply, so it should be rejected.",
  },

  coverage: {
    title: "Coverage matrix",
    answers: "For every current requirement and every product: is there an approved artifact that meets it on the chosen date?",
    entries: [
      { term: "Requirement", kind: "column", short: "One row per current requirement: section and citation.", text: "Each row is one current requirement: its section, and below it the citation of the regulation." },
      { term: "Citation", kind: "line", ...CITATION },
      { term: "Product columns", kind: "column", short: "One column per product; SYN- marks a fictitious demo product.", text: "One column per product. " + PRODUCT },
      ...COVERAGE_COLOURS,
      { term: "Warning icon", kind: "icon", short: "Confirmed not applicable, yet approved mappings exist. One of the two decisions needs another look.", text: "An orange triangle on a not-applicable cell: approved mappings exist although the pair was confirmed not applicable. One of the two decisions needs another look." },
      { term: "As of", kind: "filter", short: "The date the matrix is computed for; default today in India.", text: "The date the matrix is computed for (default: today in India). It selects which artifact versions and regulations are in force; applicability decisions always reflect current knowledge." },
      { term: "Summary badges", kind: "badge", short: "How many cells have each status, out of all requirement x product cells.", text: "How many cells have each status, out of all requirement x product cells (the total is shown next to them)." },
      ...APPLICABILITY_ENTRIES,
      { term: "Cell panel", kind: "section", short: "Click a cell for its status, reason, mappings by status and covering artifacts.", text: "Click a cell for its details: the status and reason, for not-applicable cells the confirmed reason and what the cell would be if it applied, the number of mappings by status, the artifacts that cover it, and the last rejection with its comment." },
    ],
    todo: [
      RULES.covered,
      "Uncovered cells are the gaps: open the review queue for pending suggestions, or propose a mapping.",
      RULES.notApplicable,
      "A warning icon means two decisions contradict each other: check the not-applicable decision and the approved mappings.",
      "Change the as-of date to see coverage when a new artifact version or regulation takes effect.",
    ],
    related: [
      { to: "/queue", label: "Review queue" },
      { to: "/impacts", label: "Change impacts" },
      { to: "/", label: "Dashboard" },
    ],
    fallbackExample: "Para 4.1 of SYN-IRA/PFD/CIR/2025/41 for product SYN-ECP is uncovered because there is no mapping at all.",
  },

  impacts: {
    title: "Change impacts",
    answers: "Which earlier decisions need another look because the regulation's wording or the artifact changed, and how urgent is each?",
    entries: [
      ...URGENCY_ENTRIES,
      { term: "No end date", kind: "badge", short: "A newer version exists, but the old one has no expiry date.", text: "The newer version exists but the old one has no expiry date." },
      { term: "New wording", kind: "badge", short: "The regulation's text for this section was replaced.", text: "The regulation's text for this section was replaced; decisions on the old wording must be reassessed." },
      { term: "New artifact version", kind: "badge", short: "The artifact has a newer version; approvals of the old one must be reassessed.", text: "The artifact has a newer version; approvals of the old version must be reassessed for the new one." },
      { term: "Resolved", kind: "badge", short: "The new version has been decided: approved, rejected or not applicable.", text: "Someone already decided the new version (approved, rejected or not applicable). A pending proposal keeps the item open." },
      { term: "Header line", kind: "line", short: "Product, citation of the regulation, and when the change takes or took effect.", text: "The product, the citation of the regulation, and when the change takes or took effect. " + CITATION.text },
      { term: "Decided on the old version", kind: "line", short: "The earlier decision that may no longer hold.", text: "The earlier decision: section, artifact code and version, approved or not applicable, by whom and when." },
      { term: "Newest version", kind: "line", short: "What the decision should now be about: current wording, newest artifact version.", text: "What the decision should now be about: the current wording and the newest artifact version not yet expired, with the date it takes effect." },
      { term: "Progress", kind: "line", short: "How far the decision on the new version is.", text: "How far the new version is: not started, pending decision (with a link to it), approved, rejected or not applicable." },
      { term: "Word diff", kind: "section", short: "What the wording change did: red struck through = removed, green underlined = added.", text: "What the wording change did, word by word: struck through in red = removed, underlined in green = added." },
      { term: "Open / Resolved / All", kind: "filter", short: "Items still needing a decision on the new version, decided ones, or both.", text: "Items still needing a decision on the new version, items already decided, or both." },
      { term: "Urgency", kind: "filter", short: "Show only one urgency.", text: "Show only one urgency." },
      { term: "Carry forward", kind: "button", short: RULES.carryForward, text: "Propose the earlier decision again on the newest version. " + RULES.carryForward + " For a not-applicable decision a new reason is required, because the old one was written for the old wording. Shown while nothing exists on the new version yet." },
    ],
    todo: [
      "Work through overdue items first.",
      "Read the word diff before carrying a decision forward: if the new wording changes the obligation, review the artifact instead.",
      RULES.carryForward + " " + MAKER_CHECKER,
    ],
    related: [
      { to: "/coverage", label: "Coverage matrix" },
      { to: "/queue", label: "Review queue" },
    ],
    fallbackExample: "Regulation 11(3) changed on 3 Feb 2026 from fifteen to fourteen days; the approval of CGL-G02 v1 on the old wording is overdue for reassessment, and a decision on the new wording is pending.",
  },

  aiEvidence: {
    title: "AI learning evidence",
    answers: "Does the AI's learning from reviewers' decisions make its suggestions better, and how do we know?",
    entries: [
      { term: "Synthetic simulation", kind: "section", short: "A simulated reviewer on made-up data with known answers. It shows how the method behaves, not accuracy on real IRDAI text.", text: "A simulated reviewer works through a made-up world whose correct answers are known, round by round. It shows how the method behaves; it is not evidence about accuracy on real IRDAI text. The plan was written down before the runs and nothing was tuned afterwards." },
      { term: "order", kind: "metric", short: "The order the simulated reviewer works in: uncertainty, confidence or random.", text: "The order the simulated reviewer works in: uncertainty (closest to 50% first), confidence (highest first) or random." },
      { term: "promotions", kind: "metric", short: "How many times a newly trained model replaced the one in use.", text: "How many times a newly trained model replaced the one in use (it must beat it on the audit sample)." },
      { term: "held-out AP round 0 -> 6", kind: "metric", short: "Ranking quality on requirements nobody reviewed, at the start and after round 6 (1.0 = perfect).", text: "Average precision on requirement families nobody reviewed, at the start and after round 6: how well the AI ranks correct pairs above wrong ones (1.0 = perfectly). Falling = learning made it worse." },
      { term: "precision 0 -> 6", kind: "metric", short: "Share of shown suggestions that are correct, at the start and at the end.", text: "Of the suggestions a reviewer would see, the share that are correct, at the start and at the end." },
      { term: "recall 0 -> 6", kind: "metric", short: "Share of all correct pairs that are suggested, at the start and at the end.", text: "Of all correct pairs, the share that are suggested, at the start and at the end." },
      { term: "Brier 0 -> 6", kind: "metric", short: "Average squared gap between confidence and truth, at the start and at the end. Lower is better.", text: "The average squared gap between the AI's confidence and what is true (0 = perfect; lower is better)." },
      { term: "worst AP of any round", kind: "metric", short: "The lowest held-out average precision in any round.", text: "The lowest held-out average precision in any round: shows a drop even if it recovered later." },
      { term: "conflicts shown 0 -> 6 (fewest)", kind: "metric", short: "Held-out conflicting pairs shown to reviewers at the start and the end, with the fewest in any round.", text: "Of the held-out pairs whose figures conflict, how many are shown to reviewers at the start and at the end (in brackets: the fewest in any round). Conflicts must reach reviewers so they are rejected." },
      { term: "round", kind: "metric", short: "The simulated review round (0 = before any decision).", text: "The simulated review round (0 = before any decision)." },
      { term: "decisions (+/-)", kind: "metric", short: "Reviewer decisions so far, with approvals (+) and rejections (-).", text: "Reviewer decisions so far, with approvals (+) and rejections (-)." },
      { term: "champion", kind: "metric", short: "The model version in use after this round.", text: "The model version in use after this round. " + MODEL_VERSION.text },
      { term: "event", kind: "metric", short: "What happened to the newly trained model: promoted, or kept back.", text: "What happened to the newly trained model: promoted, or kept back (with the rule it failed)." },
      { term: "suggested", kind: "metric", short: "How many suggestions reviewers would see this round.", text: "How many suggestions reviewers would see this round." },
      { term: "precision", kind: "metric", short: "Of the suggestions shown, the share that are correct.", text: "Of the suggestions shown, the share that are correct." },
      { term: "recall", kind: "metric", short: "Of all correct held-out pairs, the share that are shown.", text: "Of all correct held-out pairs, the share that are shown." },
      { term: "conflicts flagged", kind: "metric", short: "Held-out conflicts shown with a mismatch flag.", text: "Held-out conflicts shown with a mismatch flag." },
      { term: "conflicts shown", kind: "metric", short: "Held-out conflicts shown at all, for any reason.", text: "Held-out conflicts shown at all (for any reason)." },
      { term: "AP", kind: "metric", short: "Held-out average precision (1.0 = correct pairs always ranked first).", text: "Held-out average precision (1.0 = correct pairs always ranked first)." },
      { term: "Brier", kind: "metric", short: "Average squared gap between confidence and truth. Lower is better.", text: "Average squared gap between confidence and truth (lower is better)." },
      { term: "ECE", kind: "metric", short: "Expected calibration error: gap between confidence shown and how often it is right. Lower is better.", text: "Expected calibration error: the average gap between the confidence shown and how often such suggestions are really correct (lower is better)." },
      { term: "version", kind: "metric", short: "A model version in section 5: the cold start or a model trained in one round.", text: "A model version of section 5's run: the cold start (version 0, hand-set weights) or a model trained after a round of reviewer decisions. " + MODEL_VERSION.text },
      { term: "status", kind: "metric", short: "What became of the version: cold start, champion (in use), retired (replaced) or rejected (never used).", text: "cold start: the starting model; champion: the model in use at the end; retired: a former champion; rejected: a challenger that did not pass the promotion tests, so it was never used." },
      { term: "trained", kind: "metric", short: "The simulation round after which the version was trained.", text: "The simulation round after which the version was trained, on every reviewer decision up to then." },
      { term: "P@1", kind: "metric", short: "Precision at 1: how often a cell's top-ranked artifact is a right one.", text: "For each held-out requirement x product cell that has at least one right artifact, whether the artifact the model ranks first is right; averaged over the cells (1.0 = always)." },
      { term: "P@3", kind: "metric", short: "Precision at 3: right artifacts among a cell's top 3, divided by 3.", text: "Right artifacts among the three the model ranks highest, divided by 3, averaged over the cells. A cell has one or two right artifacts, so the best possible is below 1." },
      { term: "R@5", kind: "metric", short: "Recall at 5: the share of a cell's right artifacts that are among its top 5.", text: "Of each cell's right artifacts (retrieved or not), the share the model ranks in its top five, averaged over the cells (1.0 = none missed)." },
      { term: "threshold", kind: "metric", short: "The version's showing threshold: suggestions at or above it are shown.", text: "The probability at or above which the version shows a suggestion (its threshold rule); learned versions choose the lowest with 80% precision on the audit sample." },
      { term: "approved, shown, confidence >= 0.8", kind: "metric", short: "Of the suggestions the version would show with confidence 0.8 or more, the share a correct reviewer approves.", text: "Of the held-out suggestions the version would show with a confidence of 0.8 or more, how many a reviewer following the known answers would approve, with the counts." },
      { term: "approved, shown, < 0.8", kind: "metric", short: "The same for the suggestions it would show with confidence below 0.8.", text: "Of the held-out suggestions the version would show with a confidence below 0.8 (its threshold rule or the conflict rule), how many a reviewer following the known answers would approve." },
      { term: "correct above threshold", kind: "metric", short: "Of every retrieved pair at or above the version's threshold, the share that is right.", text: "Every retrieved held-out pair at or above the version's own threshold (what its threshold rule would show): the share that is right." },
      { term: "correct below threshold (missed)", kind: "metric", short: "Of every retrieved pair below the threshold (hidden), the share that is right: work the version misses.", text: "Every retrieved held-out pair below the version's threshold, which it would not show: the share that is right. A higher share means more right pairs hidden from reviewers." },
      { term: "decisions", kind: "metric", short: "Reviewer decisions the challenger was trained on.", text: "How many reviewer decisions the challenger was trained on." },
      { term: "precision at threshold", kind: "metric", short: "The challenger's precision at its threshold on the audit sample, out-of-fold.", text: "On the decided audit sample, out-of-fold: of the pairs at or above the challenger's threshold, the share reviewers approved." },
      { term: "decision", kind: "metric", short: "Whether the challenger replaced the champion, and if not, which promotion test it failed.", text: "promoted: it passed every test (enough audit decisions, average precision +0.01, 80% of bootstrap resamples won, Brier and precision guards); otherwise the tests it failed." },
      { term: "Every round", kind: "button", short: "Opens the table of every round for that run.", text: "Opens the table of every round for that run." },
    ],
    todo: [
      "Compare run 1 and 2 (before the fix) with run 3 (after): the uncertainty order made the first design worse; the audit sample and anchored training fixed it.",
      "Run 4 adds the conflict rule: every held-out conflict reaches reviewers.",
      "In the real system, decide the audit sample first: the evaluation relies on it.",
    ],
    related: [
      { to: "/", label: "Dashboard" },
      { to: "/queue?view=audit", label: "Audit sample in the review queue" },
    ],
    fallbackExample: "In run 1, working through the most uncertain suggestions first, the first design was promoted once and its held-out AP fell from 0.980 to 0.301: learning made it worse, which the fix in run 3 corrects.",
  },
  admin: {
    title: "Administration",
    answers: "Who can use RegBridge with which rights, and which services hold working API keys?",
    entries: [
      { term: "Users / Service accounts", kind: "filter", short: "People's accounts, or the programs (like the AI service) that use API keys.", text: "Users lists every account, people and service accounts, with role and state. Service accounts shows each program account with its API keys." },
      { term: "Role filter", kind: "filter", short: "Show only one role.", text: "Show only admins, reviewers, viewers or service accounts." },
      { term: "Active filter", kind: "filter", short: "Show only active or only inactive accounts.", text: "Show only active accounts (can log in) or only inactive ones (deactivated; nothing is ever deleted)." },
      { term: "User", kind: "column", short: "Display name and email; the email is the login name.", text: "The display name (shown on decisions and in histories) and the email, which is the login name and unique regardless of case. Your own row is marked (you)." },
      { term: "Role", kind: "column", short: "What the account may do: admin, reviewer, viewer or service.", text: "admin = everything a reviewer can, plus users, service accounts and API keys; reviewer = read everything and decide mappings, applicability and imports; viewer = read everything, including the audit histories, no decisions; service = a program: submits AI suggestions with an API key, never reviews." },
      { term: "Role badge", kind: "badge", short: "The account's role: admin, reviewer, viewer or service.", text: "The account's role. A change ends the user's sessions, so the new rights apply from the next login." },
      { term: "Status", kind: "column", short: "Whether the account can log in now: active or inactive, locked, wrong passwords, temporary password.", text: "Whether the account can log in now, and why not: inactive, locked after wrong passwords, or still on a temporary password." },
      { term: "Active badge", kind: "badge", short: "active = can log in (or use its keys); inactive = deactivated, nothing deleted.", text: "active: the account can log in, or a service account's keys work. inactive: deactivated by an admin; its decisions and history stay, and it can be reactivated." },
      { term: "Locked badge", kind: "badge", short: "5 wrong passwords in a row lock new logins for 15 minutes. Open sessions keep working.", text: "After 5 wrong passwords in a row new logins are refused for 15 minutes (the popup shows until when, India time). Sessions already open keep working, so someone guessing a reviewer's password can't log them out. Unlock ends it early." },
      { term: "Wrong passwords badge", kind: "badge", short: "Wrong passwords in a row since the last successful login; at 5 the account locks.", text: "How many wrong passwords were typed in a row since the last successful login (or unlock). At 5 the account locks for 15 minutes." },
      { term: "Temporary password badge", kind: "badge", short: "Created or reset by an admin; at the next login the user must choose their own.", text: "The account still has a temporary password from an admin (a new account or a reset). Until the user chooses their own, they can only change their password." },
      { term: "Created", kind: "column", short: "When the account was created (India time).", text: "When the account was created (India time). The History button shows by whom." },
      { term: "Actions", kind: "column", short: "Change role, deactivate or reactivate, reset password, unlock, history. Each asks for confirmation.", text: "Every action opens a dialog that says what will happen; nothing changes until you confirm. On your own row Deactivate and Reset password are disabled: use Change password in your user menu." },
      { term: "Create user", kind: "button", short: "A new person's account with a temporary password, shown once.", text: "Creates an account for a person (admin, reviewer or viewer) with a temporary password, shown once with a copy button. Pass it on safely; at the first login they must choose their own. Service accounts are created on their tab." },
      { term: "Change role", kind: "button", short: "Gives the account another role; its sessions end.", text: "Gives the account another role and ends its sessions. RegBridge refuses to demote the last active admin, so someone can always manage users." },
      { term: "Deactivate", kind: "button", short: "Stops the account from logging in; nothing is deleted.", text: "The account can no longer log in, its sessions end at once, and a service account's keys stop working. Its decisions and history stay. Not allowed on yourself, nor on the last active admin." },
      { term: "Reactivate", kind: "button", short: "Lets a deactivated account log in again.", text: "The account can log in again with its current password, or its unexpired keys work again." },
      { term: "Reset password", kind: "button", short: "A new temporary password, shown once; the user's sessions end.", text: "Replaces the password with a temporary one, shown once; the user's sessions end and at the next login they must choose their own. Not for yourself (use Change password) and not for service accounts (they use keys)." },
      { term: "Unlock", kind: "button", short: "Ends a lockout now and resets the count of wrong passwords.", text: "Ends a lockout early and resets the count of wrong passwords. If the wrong passwords weren't the user's own, a password reset may be wiser." },
      { term: "History", kind: "button", short: "Who changed what on this account and when, from the audit log.", text: "Every change to the account from the audit log, oldest first: created, role changes, deactivation and reactivation, password resets and own changes, wrong passwords, lockouts and unlocks, with who did it and when. Failed logins have no actor: nobody is logged in yet. Password hashes are never recorded." },
      { term: "Shown once", kind: "section", short: "A temporary password or a new API key appears once; RegBridge keeps only a hash.", text: "Temporary passwords and new API keys appear once, with a copy button. RegBridge stores only a hash (BCrypt for passwords, SHA-256 for keys), the answer is never cached (Cache-Control: no-store), and the page forgets it when the dialog closes. If it is lost, reset the password or create another key." },
      { term: "Create service account", kind: "button", short: "An account for a program, like the AI service: no password, API keys only.", text: "Creates an account with the role service: it can submit AI suggestions and read what it matches against, never review. It has no password; create an API key for it next." },
      { term: "Create API key", kind: "button", short: "A new key for the service account, shown once. At most 2 work at the same time.", text: "Creates a key (label, valid 1 to 365 days, default 180), shown once. At most 2 keys work at the same time, so you can rotate: create the new key, switch the service to it, revoke the old one." },
      { term: "Key ID", kind: "column", short: "The key's public part, to tell keys apart; the secret part is never shown again.", text: "The key's public identifier (the part after rbk_), safe to show and to log. The secret part was shown once at creation." },
      { term: "Label", kind: "column", short: "What the key is for, as written by the admin who created it.", text: "What the key is for, as written by the admin who created it, e.g. which machine or deployment uses it." },
      { term: "Key status", kind: "column", short: "active, expired or revoked.", text: "Whether the key works now: active, expired (past its end date) or revoked (stopped by an admin, for good)." },
      { term: "Key status badge", kind: "badge", short: "active = works; expired = past its end date; revoked = stopped for good.", text: "active (green): the key works. expired (grey): past its end date. revoked (red): stopped by an admin; it can't be restored." },
      { term: "Issued", kind: "column", short: "When the key was created, and by which admin.", text: "When the key was created (India time) and by which admin." },
      { term: "Expires", kind: "column", short: "The last day the key works; rotate before it.", text: "The date the key stops working by itself. Create a new key and switch the service before then. Keys created here always expire; no expiry is possible only for a key set up directly in the database, like the seed's demo key." },
      { term: "Revoked", kind: "column", short: "When and by whom the key was revoked, if it was.", text: "When and by which admin the key was revoked; - if it never was." },
      { term: "Key actions", kind: "column", short: "Revoke a key that is no longer needed.", text: "Revoke stops a key at once and for good; switch the service to a newer key first." },
      { term: "Revoke", kind: "button", short: "Stops the key at once and for good.", text: "Stops the key at once and for good: a service still using it gets 401 from then on. Revoking twice is refused (it is already revoked)." },
    ],
    todo: [
      "Give people the smallest role that lets them work: viewer for auditors, reviewer for decisions, admin only for user management.",
      "Pass temporary passwords and keys on safely; they are shown once.",
      "Rotate API keys before they expire: new key, switch the service, revoke the old one.",
      "Deactivate instead of deleting: decisions and histories keep their author.",
      "Keep at least two admins, so one can unlock or reset the other.",
    ],
    related: [
      { to: "/", label: "Dashboard" },
    ],
    fallbackExample: "Synthetic Reviewer C (reviewer.c@regbridge.local) is an inactive reviewer: deactivated by an admin, so they can't log in, but their decisions and history stay.",
  },
  aiRuns: {
    title: "AI runs",
    answers: "What has the AI suggested, per model version and per run, and how have reviewers decided it so far?",
    entries: [
      { term: "Per model version", kind: "section", short: "Every run of the same model version added up, newest version first.", text: "Every run of the same model version added up, newest version first, from each suggestion's status now. Click a version to list its runs." },
      { term: "Model version", kind: "column", ...MODEL_VERSION },
      { term: "Synthetic run", kind: "badge", short: "Runs on the seed or other synthetic demo data, not on real regulation. Their counts say nothing about accuracy on real IRDAI text.", text: "Every run of this model version (or this run) was made on synthetic data: the seed (synthetic-mapper 0.1) or later demo runs on it. The counts show how the workflow behaves, not how accurate the AI is on real regulation." },
      { term: "Runs", kind: "column", short: "How many times the AI service submitted suggestions with this model version.", text: "How many suggestion runs this model version made. One run is one submission of up to 200 suggestions." },
      { term: "Suggested", kind: "column", short: "Suggestions created as pending mappings (skipped ones not counted).", text: "Suggestions that became pending mappings, over all runs of this version; skipped ones are not counted." },
      { term: "Pending", kind: "column", short: "Suggestions still waiting for a reviewer.", text: "Suggestions of this version still waiting for a reviewer's decision." },
      { term: "Approved", kind: "column", short: "Suggestions a reviewer approved.", text: "Suggestions of this version a reviewer approved. " + RULES.approved },
      { term: "Rejected", kind: "column", short: "Suggestions a reviewer rejected.", text: "Suggestions of this version a reviewer rejected, including those that addressed the requirement but conflicted with it." },
      { term: "Approved of decided", kind: "column", short: "Approved out of approved plus rejected, as a percentage with its counts. A first look only.", text: "Approved / (approved + rejected), shown with its counts, e.g. 90% (9 of 10). A first look only: it depends on which suggestions reviewers chose to decide. The AI's real evaluation uses the random audit sample (see AI evidence)." },
      { term: "Audit precision", kind: "column", short: "Of the decided suggestions in the audit sample, the share approved. A first look, not evaluation evidence.", text: "Approved / (approved + rejected) among this version's suggestions in the audit sample (flag \"audit: ...\", a random 20% of each run, decided whatever they look like), so the share isn't shaped by which suggestions reviewers chose first. Shown from 10 decisions; below that \"Not enough decisions yet (n = ...)\". A first look, not evaluation evidence: the AI service's own promotion rule needs at least 30 audit decisions (regbridge-ai evaluate)." },
      { term: "Median review time", kind: "column", short: "The typical time a reviewer looked at this version's suggestions before deciding, with the count. Indicative.", text: "The median of the review times: the visible time between opening a mapping's detail page and approving or rejecting it, measured by the reviewer's browser (paused while the tab is hidden). Only decisions made on the detail page are timed (not those from the queue list), and times over an hour are left out. Shown from 10 timed decisions, with their count. Indicative, not tamper-proof: the browser reports it. Compare it with a manual baseline (minutes per requirement without AI) to estimate time saved (docs/limitations-and-next-steps.md). Per model version: decisions on that version's suggestions." },
      { term: "Miss rate", kind: "metric", short: "Of the approved mappings that are either manual or AI-suggested, the share a reviewer added by hand: pairs the AI didn't suggest.", text: "Approved manual mappings / (approved manual + approved AI-suggested mappings), on current requirements, all model versions together; carried-forward and imported mappings are left out of both sides. Limit: a manual mapping counts as a miss even if the AI never had a chance to suggest that pair (e.g. it was added before the AI ran, or the artifact didn't exist yet). Shown from 10 approved mappings. A first look, not evaluation evidence." },
      { term: "Not enough decisions yet", kind: "metric", short: "Fewer than 10 decisions back this figure, so no percentage is shown.", text: "A share of a handful of decisions looks precise but says little, so RegBridge shows a figure only from 10 decisions on, with n, the number of decisions so far. Decisions are never invented to fill it." },
      { term: "Run", kind: "column", short: "When the run was submitted (India time) and by which service account; opens the run.", text: "When the AI service submitted the run (India time) and which service account did. Click it for the run's counts, skipped items and suggestions." },
      { term: "Submitted", kind: "column", short: "Suggestions the AI sent in this run.", text: "How many suggestions the AI service sent in this run (at most 200)." },
      { term: "Created", kind: "column", short: "Suggestions that became pending mappings.", text: "How many became pending mappings, each with the AI's rationale and flags." },
      { term: "Skipped", kind: "column", short: "Suggestions the backend did not create, each with a reason (see the run).", text: "How many the backend did not create because of the data (an existing pair, superseded wording, an expired artifact, ...); the run's page lists them by reason." },
      { term: "Decisions so far", kind: "column", short: "The run's suggestions by their status now: pending, approved, rejected.", text: "The run's created suggestions by their status now: still pending, approved or rejected." },
      { term: "Model filter", kind: "filter", short: "Show only runs of one model.", text: "Show only runs of one model name (the version filter then lists that model's versions)." },
      { term: "Version filter", kind: "filter", short: "Show only runs of one model version.", text: "Show only runs of one model version." },
      { term: "Newest first / Oldest first", kind: "sort", short: "Runs by the time they were submitted.", text: "Runs by the time they were submitted." },
    ],
    todo: [
      "Use this page for the AI's track record per version; judge accuracy on the AI evidence page (audit sample).",
      "Open a run to see what it skipped and why, and to reach each suggestion.",
      "Decide the audit sample first in the review queue: the AI's evaluation relies on it.",
    ],
    related: [
      { to: "/queue?view=audit", label: "Audit sample in the review queue" },
      { to: "/ai-evidence", label: "AI evidence" },
      { to: "/", label: "Dashboard" },
    ],
    fallbackExample: "Model version synthetic-mapper 0.1 made 1 run with 28 suggestions: 18 still pending, 9 approved and 1 rejected, so 90% (9 of 10) of the decided ones were approved. It ran on synthetic data.",
  },

  aiRunDetail: {
    title: "AI run",
    answers: "What did this run of the AI suggest, what did the backend skip and why, and how have reviewers decided its suggestions?",
    entries: [
      { term: "Model version", kind: "line", ...MODEL_VERSION },
      { term: "Synthetic run", kind: "badge", short: "A run on synthetic demo data, not on real regulation.", text: "The run was made on synthetic data (the seed or a demo run); its results say nothing about accuracy on real IRDAI text." },
      { term: "Submitted", kind: "metric", short: "Suggestions the AI sent in this run (at most 200).", text: "How many suggestions the AI service sent in this run (at most 200 per run)." },
      { term: "Created", kind: "metric", short: "Suggestions that became pending mappings.", text: "How many became pending mappings, each with the AI's rationale and flags; listed below." },
      { term: "Skipped", kind: "metric", short: "Suggestions the backend did not create; see Skipped by reason.", text: "How many the backend did not create because of the data; the reasons are listed under Skipped by reason. Malformed input would have failed the whole run instead." },
      { term: "Pending", kind: "metric", short: "Suggestions of this run still waiting for a reviewer.", text: "Created suggestions still waiting for a reviewer's decision." },
      { term: "Approved", kind: "metric", short: "Suggestions of this run a reviewer approved.", text: "Created suggestions a reviewer approved. " + RULES.approved },
      { term: "Rejected", kind: "metric", short: "Suggestions of this run a reviewer rejected.", text: "Created suggestions a reviewer rejected." },
      { term: "Skipped by reason", kind: "section", short: "Why the backend did not create some suggestions; the first reason that applies counts.", text: "For each skipped suggestion the first reason that applies, in this order: duplicate_in_batch, requirement_not_found, artifact_not_found, synthetic_real_mix, requirement_superseded, artifact_expired, not_applicable, pair_exists." },
      { term: "Reason", kind: "column", short: "Why the suggestion was not created.", text: "The skip reason, as the backend reports it." },
      { term: "Count", kind: "column", short: "How many suggestions of this run were skipped for that reason.", text: "How many suggestions of this run were skipped for that reason." },
      { term: "duplicate_in_batch", kind: "line", short: "The same requirement and artifact appeared twice in this run; the second was skipped.", text: "The run named the same requirement-artifact pair more than once; only the first was considered." },
      { term: "requirement_not_found", kind: "line", short: "No requirement with the id the AI sent.", text: "The AI named a requirement id that does not exist." },
      { term: "artifact_not_found", kind: "line", short: "No artifact with the id the AI sent.", text: "The AI named an artifact id that does not exist." },
      { term: "synthetic_real_mix", kind: "line", short: "One side is synthetic demo data and the other real; they are never paired.", text: "The requirement and the artifact are of different data kinds (synthetic and real); RegBridge never mixes them." },
      { term: "requirement_superseded", kind: "line", short: "The requirement's wording has been replaced; suggestions go to the current wording.", text: "The wording the AI used has been replaced by newer wording; suggestions must be about the current one." },
      { term: "artifact_expired", kind: "line", short: "The artifact version has expired.", text: "The artifact version is no longer in force; suggestions must be about a version that has not expired." },
      { term: "not_applicable", kind: "line", short: "Confirmed: this requirement does not apply to the artifact's product.", text: "A confirmed not-applicable decision exists for this requirement and the artifact's product, so no mapping is suggested. " + RULES.notApplicable },
      { term: "pair_exists", kind: "line", short: "A mapping for this requirement and artifact already exists (pending, approved or rejected).", text: "A mapping for this pair already exists in any status; a rejected pair is not suggested again (decisions are final)." },
      { term: "Idempotency key", kind: "line", short: "A fingerprint of the run's content: sending the same run again returns this one instead of a copy.", text: "The AI service sends a hash of the run's content. If the same run is sent again (e.g. after a network error), the backend returns this run (counts only) instead of creating duplicates. none = the run was sent without one." },
      { term: "Requirement", kind: "column", short: "The requirement's section; opens the mapping's detail page.", text: "The section of the requirement the suggestion is about; click it for the mapping's detail (both texts, the AI's rationale, the decision, the history). superseded = the wording has since been replaced." },
      { term: "Superseded wording", kind: "badge", short: "The requirement's wording has been replaced since the run.", text: "The wording this suggestion was about has since been replaced; a decision on it appears among the change impacts." },
      { term: "Artifact", kind: "column", short: "The artifact as code and version, with its product.", text: ARTIFACT_CODE.text },
      { term: "Confidence", kind: "column", ...CONFIDENCE },
      { term: "Status", kind: "column", short: "The suggestion's status now: pending, approved or rejected.", text: "The suggestion's status now: pending (waiting for a reviewer), approved or rejected (final)." },
      { term: "Status badge", kind: "badge", short: "pending (yellow), approved (green) or rejected (red).", text: "pending (yellow): waiting for a reviewer; approved (green) and rejected (red) are final. " + RULES.approved },
      { term: "Flags", kind: "column", short: "Warnings from the AI: conflict, audit sample, scope, exploration or a note.", text: FLAGS_TEXT },
      ...FLAG_ENTRIES,
    ],
    todo: [
      "Open a suggestion to decide it (pending) or to read why it was decided.",
      "Many skips for pair_exists are normal when the AI runs again over the same data.",
      "Decide the run's audit-sample suggestions first.",
    ],
    related: [
      { to: "/ai-runs", label: "AI runs" },
      { to: "/queue?view=audit", label: "Audit sample in the review queue" },
    ],
    fallbackExample: "The run of synthetic-mapper 0.1 submitted 28 suggestions, created 28 and skipped none; 18 are still pending, 9 approved and 1 rejected.",
  },
  requirements: {
    title: "Requirements",
    answers: "Which regulatory requirements does RegBridge hold, and what exactly do they say?",
    entries: [
      { term: "Section", kind: "column", short: "The section of the regulation; opens the requirement.", text: SECTION + " Click it for the full text, every earlier wording, the applicability per product and the mappings." },
      { term: "Superseded badge", kind: "badge", short: "This wording has been replaced by newer wording.", text: "This is an older wording of the section, kept unchanged for the record (requirement text is never altered; new wording is a new row). Shown when superseded wording is included." },
      { term: "Regulation", kind: "column", short: "The regulation or circular the requirement belongs to, by citation.", text: "The regulation or circular, by its citation. " + CITATION.text },
      { term: "Citation", kind: "line", ...CITATION },
      { term: "Context", kind: "line", ...CONTEXT },
      { term: "Verbatim text", kind: "column", short: "The start of the requirement exactly as published, never edited.", text: "The requirement's text exactly as the regulator published it (the English version for bilingual IRDAI documents); the detail page has all of it." },
      { term: "Retrieved", kind: "column", short: "When this wording was retrieved from its source.", text: "When this wording was retrieved from the regulator's source (India time)." },
      { term: "Search the verbatim text", kind: "filter", short: "Keyword search in the requirements' text, best matches first.", text: "Searches the verbatim text for the words you type (stemmed, so 'claims' finds 'claim'), best matches first." },
      { term: "Regulation filter", kind: "filter", short: "Only the requirements of one regulation.", text: "Show only the requirements of one regulation." },
      { term: "Include superseded wording", kind: "filter", short: "Also list older wordings that have been replaced.", text: "Off (default): current wording only. On: older wordings too, marked superseded." },
    ],
    todo: [
      "Search for a topic (e.g. grievance, cancellation) to find the requirements on it.",
      "Open a requirement to see what changed between its wordings and whether it applies to each product.",
    ],
    related: [
      { to: "/coverage", label: "Coverage matrix" },
      { to: "/impacts", label: "Change impacts" },
      { to: "/queue?view=applicability", label: "Pending applicability proposals" },
    ],
    fallbackExample: "Regulation 11(3) of SYN-IRA/REG/2025/03 requires grievances to be resolved within fourteen days; an older wording said fifteen.",
  },

  requirementDetail: {
    title: "Requirement",
    answers: "What exactly does this requirement say, how did its wording change, does it apply to each product, and which artifacts are mapped to it?",
    entries: [
      { term: "Superseded badge", kind: "badge", short: "This wording has been replaced by newer wording.", text: "This wording has been replaced; it is kept unchanged for the record. Decisions on it (approved mappings, not-applicable decisions) appear among the change impacts." },
      { term: "Citation", kind: "line", ...CITATION },
      { term: "Context", kind: "line", ...CONTEXT },
      { term: "Verbatim text", kind: "section", short: "The requirement exactly as published, never edited.", text: "The requirement's text exactly as the regulator published it (the English version of a bilingual IRDAI document). It is never edited: changed wording is stored as a new version." },
      { term: "Source", kind: "line", short: "Where the text was retrieved from, and when.", text: "The source document and its address, and the date the text was retrieved." },
      { term: "Version history", kind: "section", short: "Every wording of this section, oldest first, with what changed each time.", text: "Every wording of this section, oldest first: the first in full, each later one as a word diff from the one before (struck through in red = removed, underlined in green = added). Opening an older wording shows its own applicability and mappings." },
      { term: "Current badge", kind: "badge", short: "The wording in force now.", text: "The newest wording, the one decisions and suggestions are about now." },
      ...APPLICABILITY_ENTRIES,
      { term: "Artifact", kind: "column", short: "The artifact mapped to this wording; opens the mapping.", text: ARTIFACT_CODE.text + " Click it for the mapping's detail." },
      { term: "Mapping status", kind: "column", short: "pending, approved or rejected.", text: "The mapping's status: pending (waiting for a reviewer), approved or rejected (final). " + RULES.approved },
      { term: "Mapping status badge", kind: "badge", short: "pending (yellow), approved (green) or rejected (red).", text: "pending (yellow), approved (green) or rejected (red). " + RULES.approved },
      { term: "Flags", kind: "column", short: "Warnings from the AI: conflict, audit sample, scope, exploration or a note.", text: FLAGS_TEXT },
      ...FLAG_ENTRIES,
    ],
    todo: [
      "Read the version history before carrying a decision forward: did the obligation change?",
      RULES.notApplicable,
      "A pending proposal you didn't make: confirm or reject it (a rejection needs a reason).",
    ],
    related: [
      { to: "/requirements", label: "Requirements" },
      { to: "/coverage", label: "Coverage matrix" },
      { to: "/queue?view=applicability", label: "Pending applicability proposals" },
    ],
    fallbackExample: "Regulation 11(3) was reworded once (fifteen days became fourteen); it is confirmed not applicable to no product, and two artifacts are mapped to the current wording.",
  },
  imports: {
    title: "Regulation imports",
    answers: "Which regulation documents have been imported, and which imports wait for a second reviewer?",
    entries: [
      { term: "Import", kind: "column", short: "When the import was created and by whom; opens its preview.", text: "When a reviewer created the import batch (India time) and who; click it for the preview and the decision." },
      { term: "Regulation", kind: "column", short: "The regulation the import amends, by citation.", text: "The existing regulation the import writes a new version of." },
      { term: "Citation", kind: "line", ...CITATION },
      { term: "Status", kind: "column", short: "pending, confirmed, rejected or cancelled.", text: "Where the import stands; only a confirmed import has changed the regulation." },
      { term: "Status badge", kind: "badge", short: "pending (yellow), confirmed (green), rejected (red) or cancelled (grey).", text: "pending: waits for a second reviewer; nothing has changed yet. confirmed: written into the regulation. rejected (by a second reviewer, with a reason) or cancelled (by its creator): nothing changed, and the document can be imported again." },
      { term: "Sections", kind: "column", short: "How the import's sections were classified: changed, new, unchanged, retired.", text: "changed: new wording for an existing section (the old one is superseded); new: a section the regulation didn't have; unchanged: the same text (whitespace ignored); retired: stops being current." },
      { term: "Reviewed", kind: "column", short: "Who confirmed, rejected or cancelled it, and when.", text: "The second reviewer who confirmed or rejected the import (or its creator, who cancelled it) and when." },
      { term: "AI-proposed badge", kind: "badge", short: "The AI service proposed this import from the document's text; a person decides it.", text: "The AI service read the stored document's text, split it into sections (numbered paragraphs, each with its verbatim text and page) and created the import as its maker. It can only propose: it never confirms, rejects or cancels, so any reviewer can be the second person and confirm or reject it (an AI-proposed import can't be cancelled; reject it instead). Check its sections against the document like any other import." },
      { term: "Status filter", kind: "filter", short: "Show only imports with one status.", text: "Show only pending, confirmed, rejected or cancelled imports." },
      { term: "New import", kind: "button", short: "Upload a regulation document and enter its sections.", text: "Starts an import: upload the document, then enter the regulation it amends and its sections verbatim. Nothing changes until a second reviewer confirms it." },
    ],
    todo: [
      "Open a pending import you didn't create, check its sections against the document, and confirm or reject it.",
      "For the demo, use the fictitious amendment in docs/demo/ (two minutes).",
    ],
    related: [
      { to: "/requirements", label: "Requirements" },
      { to: "/impacts", label: "Change impacts" },
    ],
    fallbackExample: "An import into SYN-IRA/REG/2025/03 by Synthetic Reviewer A changes one section and adds one; it waits for a second reviewer.",
  },

  newImport: {
    title: "New import",
    answers: "How does a new version of a regulation get into RegBridge?",
    entries: [
      { term: "The regulation document", kind: "section", short: "Upload the published file first; it is stored with its fingerprint (SHA-256).", text: "The document as published (PDF, HTML or plain text, at most 20 MB), with where and when it was retrieved. It is stored unchanged with its SHA-256; uploading the same bytes again points to the stored copy." },
      { term: "The batch", kind: "section", short: "The regulation it amends and its sections, verbatim.", text: "Choose the existing regulation the document amends, then one row per section with its text copied exactly from the document. Sections not listed stay current; list sections that end under Retire sections. (Creating a new regulation and renumbering are done through the API: see Open items.)" },
      { term: "Verbatim text", kind: "field", short: "The section's text exactly as published; it is stored as entered and never edited.", text: "Copy the text exactly (for bilingual IRDAI documents, the English version). Whitespace-only differences count as unchanged; anything else is new wording. The confirming reviewer checks it against the document." },
      { term: "Corrected from OCR", kind: "field", short: "Tick when you typed the text as printed because the page's OCR text was wrong.", text: "Shown only for a document with scanned pages and an OCR text layer. Verbatim means the text as printed on the official page: correct OCR errors (e.g. 111 for III) against the page image and tick this; the section records that it was corrected from OCR and by you. The confirming reviewer compares it with the page image and signs it off." },
      { term: "Document id", kind: "line", short: "The stored document's id; the AI service needs it to propose the sections.", text: "Instead of entering the sections by hand, the AI service can propose them from the document's text: regbridge-ai propose-sections <document id> --submit (with the regulation it amends or a new one). Its import then appears under Regulation imports, marked AI-proposed, for a reviewer to check and decide." },
      { term: "Retire sections", kind: "field", short: "Sections that stop being current, one per line.", text: "Sections of the regulation the document repeals, one per line; their decisions become change impacts." },
    ],
    todo: [
      "Upload the document, choose the regulation, enter each section exactly, then create the import.",
      "A second reviewer confirms it on its page (maker-checker).",
    ],
    related: [
      { to: "/imports", label: "Regulation imports" },
    ],
    fallbackExample: "Upload the amendment, choose SYN-IRA/REG/2025/03, enter Regulation 14(5) with its new wording and Regulation 14(6) as a new section, then create the import.",
  },

  importDetail: {
    title: "Regulation import",
    answers: "What exactly will this import change, and should it be confirmed?",
    entries: [
      { term: "Status badge", kind: "badge", short: "pending (yellow), confirmed (green), rejected (red) or cancelled (grey).", text: "pending: waits for a second reviewer; nothing has changed yet. confirmed: written into the regulation. rejected (by a second reviewer, with a reason) or cancelled (by its creator): nothing changed, and the document can be imported again." },
      { term: "AI-proposed badge", kind: "badge", short: "The AI service proposed this import from the document's text; a person decides it.", text: "The AI service read the stored document's text, split it into sections (numbered paragraphs, each with its verbatim text and page) and created the import as its maker. It can only propose: it never confirms, rejects or cancels, so any reviewer can be the second person and confirm or reject it (an AI-proposed import can't be cancelled; reject it instead). Check its sections against the document like any other import." },
      { term: "Document", kind: "line", short: "The uploaded file; download it to check the sections against it.", text: "The document as uploaded (never altered), with its size, SHA-256 fingerprint and source. Download it to check that each section's text is verbatim." },
      { term: "Action badge", kind: "badge", short: "changed (orange), new (green), unchanged (grey) or retired (red).", text: "How each section was classified against the regulation's current wording: changed, new, unchanged (whitespace ignored) or retire." },
      { term: "Section", kind: "column", short: "The section, as entered; after confirmation it links to the new requirement.", text: "The section, matched to the regulation's current sections by name (whitespace and case ignored). Once confirmed, it opens the requirement it created." },
      { term: "Action", kind: "column", short: "What confirming does with this section.", text: "new: becomes a current requirement. changed: the new wording supersedes the old one. unchanged: nothing. retire: stops being current." },
      { term: "Context", kind: "line", ...CONTEXT },
      { term: "Text", kind: "column", short: "The verbatim text; for a changed section, the word diff from the current wording.", text: "For a changed section the word diff from the current wording (struck through in red = removed, underlined in green = added); otherwise the text as entered." },
      { term: "Maker's note", kind: "line", short: "A note from the import's maker about this section, for the confirming reviewer.", text: "Written by whoever created the import. The AI service notes, for example, a hyphen at a line end that it kept (\"com-municated\"): the printed line breaks there, and only the page shows whether the word has a hyphen of its own. Compare with the page image before confirming." },
      { term: "Text extraction", kind: "line", short: "Whether the document's text could be read, so each section is checked against it automatically.", text: "At upload, the document's text is read page by page. Extracted: every section is checked against it. A PDF whose own permissions forbid extracting text is respected: nothing is extracted, and every section is compared with the pages by eye (the pages can still be viewed). HTML has no pages; an unreadable file can't be checked; documents stored before this existed aren't checked." },
      { term: "Verbatim check", kind: "column", short: "Whether the section's text is word for word in the document, and on which page.", text: "When the import was created, each section's text was looked for in the document's text. Line breaks, spacing, a word split by a hyphen at a line end, ligatures and repeated page headers and footers don't count; every other character does, so a changed figure, word or punctuation mark is not found. The confirming reviewer must sign off every section the check could not confirm." },
      { term: "Verbatim badge", kind: "badge", short: "found on page n (green), not found (red) or not checked (yellow).", text: "found: the text is in the document on that page (pages, if it runs over a page break); the requirement's source link points there. not found: the note says where the closest passage is and where the wording parts; compare with the page, then fix the batch (reject it) or sign it off with a reason. not checked: the document has no text to compare with; compare by eye and sign it off." },
      { term: "OCR badge", kind: "badge", short: "The page's text is OCR from a scan: it may contain recognition errors.", text: "The page is a scanned image with an invisible OCR text layer. OCR can misread characters (e.g. 111 for III), so a section may be correct even when the check doesn't find it: compare with the page image." },
      { term: "Corrected from OCR badge", kind: "badge", short: "Its maker corrected OCR errors in this text against the page image.", text: "Verbatim means the text as printed on the official page. On a scanned page the OCR text layer can misread characters (e.g. 111 for III); the maker typed the text as printed and recorded that they corrected it from OCR, with their name. The verbatim check then usually doesn't find it in the OCR text: the confirming reviewer compares it with the page image and signs it off." },
      { term: "Page image", kind: "button", short: "Opens the page as printed, to compare with the section's text.", text: "The page of the stored PDF, rendered as an image (also for PDFs that forbid extracting text, as long as they allow printing). Compare the section's text with it word for word." },
      { term: "Sign-off", kind: "field", short: "The confirming reviewer's reason for accepting a section the check could not confirm.", text: "Required for every section the verbatim check found not found or not checked: compare the text with the document's page and say why it is right (e.g. \"the PDF's text layer drops the hyphen in 'piece-meal'; the printed page has it\"). Recorded with your name and the time, and never changed. If the text is wrong, reject the import instead." },
      { term: "Impact", kind: "column", short: "What a change or retirement puts up for reassessment.", text: "For a changed or retired section: the approved mappings and confirmed not-applicable decisions on the old wording that become change impacts, and the pending mappings left on the old wording." },
      { term: "Not in this import", kind: "section", short: "Current sections not in the batch: they stay current.", text: "The regulation's current sections the import doesn't mention. They stay current unless listed under Retire sections." },
      { term: "Confirm", kind: "button", short: "As a second reviewer, write the import into the regulation.", text: "Writes the new state: new sections become current, changed wording supersedes the old (creating change impacts), retired sections stop being current. Never your own import (maker-checker). A stale import (the regulation changed meanwhile) is refused." },
      { term: "Reject", kind: "button", short: "As a second reviewer, turn the import down, with a reason.", text: "Nothing changes; the reason is recorded and the document can be imported again." },
      { term: "Cancel import", kind: "button", short: "The creator withdraws their own pending import.", text: "Only the reviewer who created the import can cancel it; nothing changes. An AI-proposed import can't be cancelled: reject it, with a reason." },
    ],
    todo: [
      "Look at the verbatim check: open the page of every section that is not found or not checked.",
      "Download the document and check each section's text against it.",
      "Look at the impact: approvals on changed wording will need another look.",
      "Confirm or reject (a different reviewer from the creator).",
    ],
    related: [
      { to: "/imports", label: "Regulation imports" },
      { to: "/impacts", label: "Change impacts" },
      { to: "/requirements", label: "Requirements" },
    ],
    fallbackExample: "The import changes Regulation 14(5) (thirty days become twenty-one) and adds Regulation 14(6); confirming puts the approvals on the old 14(5) wording up for reassessment.",
  },
} satisfies Record<string, PageGuide>;

export type GuideId = keyof typeof PAGE_GUIDES;
export const GUIDE_IDS = Object.keys(PAGE_GUIDES) as GuideId[];

export function guideEntry(page: GuideId, term: string): GuideEntry | undefined {
  return (PAGE_GUIDES[page].entries as GuideEntry[]).find((entry) => entry.term === term);
}

/** A share with the counts it comes from: "90% (9 of 10)"; "-" when nothing is counted. */
export function shareText(part: number, total: number): string {
  return total > 0 ? `${Math.round((part / total) * 100)}% (${part} of ${total})` : "-";
}

/** A duration in words: "45 s", "1 min 40 s", "12 min". */
export function formatDuration(seconds: number): string {
  const whole = Math.round(seconds);
  const minutes = Math.floor(whole / 60);
  const rest = whole % 60;
  return minutes === 0 ? `${rest} s` : rest === 0 ? `${minutes} min` : `${minutes} min ${rest} s`;
}

/** The median review time with its count, from the minimum number of timed decisions; otherwise how many there are. */
export function reviewTimeText(medianSeconds: number | null, timed: number, minimum: number): string {
  return timed >= minimum && medianSeconds != null
    ? `${formatDuration(medianSeconds)} (${timed} timed decisions)`
    : `Not enough timed decisions yet (n = ${timed})`;
}

/**
 * A share that is only shown when enough decisions back it: "x% (a of b)" from the minimum on, otherwise "Not enough
 * decisions yet (n = b)", so a share of 2 decisions never looks meaningful.
 */
export function firstLook(part: number, total: number, minimum: number): string {
  return total >= minimum && total > 0 ? shareText(part, total) : `Not enough decisions yet (n = ${total})`;
}

// ---------------- worked examples from the page's first row ----------------

const pct = (value: number | null | undefined) => (value == null ? null : `${Math.round(value * 100)}%`);

export function queueExample(item: MappingItem | undefined): string {
  if (!item?.requirement || !item.artifact) {
    return PAGE_GUIDES.queue.fallbackExample;
  }
  const who = item.origin === "ai_suggested"
    ? `is suggested by the AI (model ${item.suggestion?.model ?? "?"} ${item.suggestion?.modelVersion ?? ""})`
    : `was proposed (${(item.origin ?? "").replace("_", " ")}) by ${item.createdByName ?? "a reviewer"}`;
  const confidence = pct(item.confidence);
  const flags = item.flags.length === 0 ? "It has no flags" : `It is flagged: ${item.flags.join("; ")}`;
  const state = item.status === "pending"
    ? "it waits for a reviewer other than its creator"
    : `it was ${item.status} by ${item.reviewerName ?? "a reviewer"}`;
  return `${item.requirement.section} of ${item.requirement.regulationCitation} ${who} to be met by ${item.artifact.type} `
    + `${item.artifact.code} version ${item.artifact.version} of product ${item.artifact.productCode} ("${item.artifact.title}")`
    + `${confidence ? `, with ${confidence} confidence: the AI estimates a ${confidence} chance that a reviewer approves it` : ""}. `
    + `${flags}; ${state}.`;
}

export function detailExample(item: MappingItem | undefined): string {
  if (!item?.requirement || !item.artifact) {
    return PAGE_GUIDES.mappingDetail.fallbackExample;
  }
  return `This page asks whether ${item.artifact.code} v${item.artifact.version} (${item.artifact.title}) meets `
    + `${item.requirement.section} of ${item.requirement.regulationCitation}. It is ${item.status}`
    + `${item.flags.some((f) => f.includes("_mismatch")) ? "; the AI found conflicting figures, marked in both texts" : ""}.`;
}

const STATUS_WORDS: Record<string, string> = {
  covered: "covered", pending: "pending review", uncovered: "uncovered", not_applicable: "not applicable",
};
const REASON_WORDS: Record<string, string> = {
  no_mappings: "there is no mapping at all",
  all_rejected: "every mapping was rejected",
  approved_version_not_in_force: "it is approved only for an artifact version not in force on that date",
  only_expired_versions: "it is approved only for expired artifact versions",
};

export function coverageExample(cell: CoverageCell | undefined): string {
  if (!cell) {
    return PAGE_GUIDES.coverage.fallbackExample;
  }
  const status = STATUS_WORDS[cell.status ?? ""] ?? cell.status;
  let why = "";
  if (cell.status === "not_applicable") {
    why = ` (confirmed: "${cell.applicabilityDecision?.reason ?? ""}")`;
  } else if (cell.reason) {
    why = ` because ${REASON_WORDS[cell.reason] ?? cell.reason}`;
  } else if (cell.status === "covered") {
    why = ` by ${cell.coveringArtifacts.join(", ")}`;
  }
  return `${cell.section} of ${cell.regulationCitation} for product ${cell.productCode} is ${status}${why}.`;
}

export function impactsExample(item: ImpactItem | undefined): string {
  if (!item?.source || !item.target) {
    return PAGE_GUIDES.impacts.fallbackExample;
  }
  const change = item.type === "requirement_superseded" ? "its wording changed" : "a newer artifact version exists";
  return `For ${item.product?.code}, ${item.source.requirement?.section} with ${item.source.artifact?.code} `
    + `v${item.source.artifact?.version} was decided by ${item.source.decidedBy ?? "a reviewer"}, but ${change} `
    + `(${item.changeDate ? formatDate(item.changeDate) : "no date"}); it is ${(item.urgency ?? "").replace("_", " ")} and the new version is `
    + `${item.progress === "none" ? "not started" : item.progress}.`;
}

export function dashboardExample(cells: { total: number; covered: number; pending: number; uncovered: number; notApplicable: number } | undefined): string {
  if (!cells) {
    return PAGE_GUIDES.dashboard.fallbackExample;
  }
  return `Of ${cells.total} cells, ${cells.covered} are covered, ${cells.pending} wait for review, ${cells.uncovered} `
    + `are uncovered and ${cells.notApplicable} are not applicable: ${cells.uncovered} requirement-product pairs have `
    + "no approved artifact yet.";
}

/** From the first row of the report's first summary table: order, promotions, AP, precision, recall, ... */
export function evidenceExample(row: string[] | undefined): string {
  if (!row || row.length < 3) {
    return PAGE_GUIDES.aiEvidence.fallbackExample;
  }
  const [order, promotions, ap] = row;
  return `In run 1 (easy world, first design), reviewing in ${order} order, a new model was promoted ${promotions} `
    + `time(s) and held-out average precision went ${ap}: below 1 and falling means learning made the ranking worse, `
    + "which runs 3 and 4 correct.";
}

/** From the first user in the list: who they are, their role and whether they can log in now. */
export function adminExample(user: UserItem | undefined): string {
  if (!user) {
    return PAGE_GUIDES.admin.fallbackExample;
  }
  const state = !user.active ? "inactive: deactivated by an admin, so they can't log in, but their decisions and history stay"
    : user.locked ? "locked after 5 wrong passwords in a row; open sessions keep working, new logins wait or need an unlock"
      : user.mustChangePassword ? "active, still on a temporary password that must be changed at the next login"
        : "active and can log in";
  return `${user.displayName} (${user.email}) is a ${user.role} account, ${state}.`;
}

/** From the newest model version's totals. */
export function aiRunsExample(row: { model: string; version: string; runs: number; suggested: number; pending: number;
  approved: number; rejected: number; synthetic: boolean } | undefined): string {
  if (!row) {
    return PAGE_GUIDES.aiRuns.fallbackExample;
  }
  return `Model version ${row.model} ${row.version} made ${row.runs} run(s) with ${row.suggested} suggestions: `
    + `${row.pending} still pending, ${row.approved} approved and ${row.rejected} rejected, so `
    + `${shareText(row.approved, row.approved + row.rejected)} of the decided ones were approved.`
    + (row.synthetic ? " It ran on synthetic data." : "");
}

/** From the run itself. */
export function aiRunDetailExample(run: RunSummary | null | undefined): string {
  if (!run) {
    return PAGE_GUIDES.aiRunDetail.fallbackExample;
  }
  const skipped = Object.entries(run.skippedByReason ?? {}).filter(([, n]) => (n ?? 0) > 0)
    .map(([reason, n]) => `${n} ${reason}`).join(", ");
  return `The run of ${run.model} ${run.modelVersion} submitted ${run.counts?.submitted ?? 0} suggestions, created `
    + `${run.counts?.created ?? 0} and skipped ${run.counts?.skipped ?? 0}${skipped ? ` (${skipped})` : ""}; `
    + `${run.decided?.pending ?? 0} are still pending, ${run.decided?.approved ?? 0} approved and `
    + `${run.decided?.rejected ?? 0} rejected.`;
}

/** From the first requirement listed (and the search, if any). */
export function requirementsExample(item: RequirementItem | undefined, q: string): string {
  if (!item) {
    return PAGE_GUIDES.requirements.fallbackExample;
  }
  const text = (item.verbatimText ?? "").slice(0, 120);
  return `${q ? `Searching for "${q}", the best match is ` : "The first requirement is "}${item.section} of `
    + `${item.regulationCitation}${item.current ? "" : " (an older, superseded wording)"}: "${text}${text.length === 120 ? "..." : ""}"`;
}

/** From the requirement itself. */
export function requirementDetailExample(requirement: RequirementDetail | undefined): string {
  if (!requirement) {
    return PAGE_GUIDES.requirementDetail.fallbackExample;
  }
  const versions = requirement.versions.length;
  return `${requirement.section} of ${requirement.regulation?.citation ?? "its regulation"} has `
    + `${versions === 1 ? "one wording" : `${versions} wordings; this is ${requirement.current ? "the current one" : "an older one"}`}`
    + `, and ${requirement.mappings.length} mapping(s) point to this wording.`;
}

/** From the newest import. */
export function importsExample(batch: ImportListItem | undefined): string {
  if (!batch) {
    return PAGE_GUIDES.imports.fallbackExample;
  }
  return `An import into ${batch.citation} by ${batch.createdByName ?? "a reviewer"} has ${batch.counts?.changed ?? 0} changed, `
    + `${batch.counts?.new ?? 0} new and ${batch.counts?.retire ?? 0} retired section(s); it is ${batch.status}.`;
}

/** From the batch itself. */
export function importDetailExample(batch: ImportBatch | undefined): string {
  if (!batch) {
    return PAGE_GUIDES.importDetail.fallbackExample;
  }
  const changed = batch.items.filter((item) => item.action === "changed").map((item) => item.section).join(", ");
  const added = batch.items.filter((item) => item.action === "new").map((item) => item.section).join(", ");
  return `This import into ${batch.regulation?.citation ?? "the regulation"} ${changed ? `changes ${changed}` : "changes no section"}`
    + `${added ? ` and adds ${added}` : ""}; it is ${batch.status}.`;
}
