/**
 * Every "How to read this page" text in one place: what each page answers, one entry per column, line, badge, colour,
 * filter, sort option and button, a worked example built from the page's first row (with a fixed fallback), what to
 * do there, and related pages. The terms stay (codes, citations, model versions); the guide defines them.
 * Column headers show the same entry in a tooltip (HelpHeader). guides.test.tsx fails when a page has no guide or a
 * header has no entry.
 */
import type { components } from "../api/schema";
import { formatDate } from "../app/format";

type MappingItem = components["schemas"]["MappingQueueItem"];
type CoverageCell = components["schemas"]["CoverageCell"];
type ImpactItem = components["schemas"]["ImpactItem"];

export type EntryKind =
  | "column" | "line" | "badge" | "colour" | "icon" | "filter" | "sort" | "button" | "field" | "section" | "metric";

export interface GuideEntry {
  /** The label as it appears on the page (a column header is looked up by exactly this text). */
  term: string;
  kind: EntryKind;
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

// ---------------- shared definitions (used on several pages) ----------------

const CITATION =
  "The regulator's reference number, read part by part between the slashes: the issuer (SYN-IRA, a fictitious " +
  "regulator standing in for IRDAI), then codes for the department, document type and subject where present " +
  "(REG = regulations, CIR = circular, NL = non-life, PFD = product filing, MOT = motor), then the year and the " +
  "serial number. SYN-IRA/NL/CIR/MOT/2025/77 is circular no. 77 of 2025 on motor insurance from the non-life department.";

const SECTION = "The section of the regulation the requirement comes from, e.g. Regulation 11(3) or Para 4.1.";

const ARTIFACT_CODE =
  "The artifact (an insurer's document or rule) as code and version: CGL-G02 v1 is version 1 of artifact CGL-G02. " +
  "In the demo data the code follows a convention (the insurer chooses its own codes): the product's short code " +
  "(CGL = commercial general liability, CVP = commercial vehicle package policy, ECP = employees' compensation " +
  "policy), then a letter for the kind of artifact (C = customer information sheet, E = extension, G = guideline, " +
  "R = rate, S = policy schedule, U = underwriting rule, W = policy wording) and a number.";

const ARTIFACT_TYPE =
  "form (a document the customer receives), rule (an underwriting or claims rule), rate (a premium or rate table), " +
  "guideline (an internal procedure).";

const PRODUCT = "The product code; SYN- marks a fictitious product of the synthetic demo data.";

const CONFIDENCE =
  "The AI's estimate that a reviewer will approve this pair, as a percentage. Once a model has been trained on " +
  "decisions it is calibrated: of all suggestions shown with 80%, about 80 in 100 are approved. A pair near 50% is " +
  "the most uncertain, and the most informative for the AI to learn from.";

const MODEL_VERSION =
  "Which model made the suggestion. The AI service's versions read version+recipe.text-model.feature-set: in " +
  "0+cold.bge-small.f1, 0 = version number (each trained model counts up), cold = untrained cold-start weights set " +
  "by hand (lr and anchored = trained on reviewers' decisions; anchored keeps the cold start as its starting point), " +
  "bge-small = the text model used to compare meanings (BAAI/bge-small-en-v1.5, run locally), f1 = feature set 1 " +
  "(the measurements the ranking uses). The seed's run is called synthetic-mapper 0.1, a made-up model name.";

const FLAGS =
  "Warnings from the AI for the reviewer. Conflict (red): figures differ between the requirement and the artifact, " +
  "e.g. 15 days vs 14 days - an artifact that conflicts is rejected. Audit sample (blue): a random 20% of each run, " +
  "used to evaluate the AI - decide these first. Scope (orange): the requirement may not apply here. Exploration " +
  "(purple): below the usual threshold, shown so the AI can learn. Note (grey): anything else, e.g. low_confidence. " +
  "Hover a badge for the full text.";

const MAKER_CHECKER =
  "Maker-checker: nobody approves or rejects a mapping they created; another reviewer must decide it (the buttons " +
  "are disabled on your own mappings and the server refuses it too).";

const APPROVE_MEANING =
  "Approve only if the artifact addresses the requirement AND complies with it. If it addresses it but conflicts " +
  "(e.g. 15 days where 14 are required), reject it, so the coverage report shows the gap.";

const REJECT_REASON = "A rejection needs a reason; it goes into the audit trail and into the AI's training data.";

const COVERAGE_COLOURS: GuideEntry[] = [
  { term: "Covered", kind: "colour", text: "Green: at least one approved mapping to an artifact version in force on the as-of date." },
  { term: "Pending review", kind: "colour", text: "Yellow: no approved mapping in force, but at least one mapping waits for a decision." },
  { term: "Uncovered", kind: "colour", text: "Red: nothing approved and nothing pending. The cell's panel says why: no mapping at all, every mapping rejected, approved only for a version not in force on that date, or approved only for expired versions." },
  { term: "Not applicable (n/a)", kind: "colour", text: "Grey hatching: a reviewer proposed and a second reviewer confirmed that this requirement does not apply to this product. It wins over any mapping status." },
];

// ---------------- the pages ----------------

export const PAGE_GUIDES = {
  dashboard: {
    title: "Dashboard",
    answers: "Where does compliance stand today, and what needs attention first?",
    entries: [
      { term: "Review", kind: "section", text: "How many mappings wait for a reviewer's decision, and how many of them are in the AI's audit sample (decide those first)." },
      { term: "Coverage", kind: "section", text: "Every current requirement against every product (a cell), as of today, by status. The bar shows the shares: green covered, yellow pending review, red uncovered, grey not applicable." },
      { term: "Change impacts", kind: "section", text: "Earlier decisions that need another look because the regulation's wording or the artifact changed, by urgency: overdue (the change has happened), due soon (within 90 days), upcoming, no end date." },
      { term: "AI suggestions", kind: "section", text: "The AI's suggestions per model version, by their status now." },
      { term: "Model version", kind: "column", text: MODEL_VERSION },
      { term: "Pending", kind: "column", text: "Suggestions of this version still waiting for a decision." },
      { term: "Approved", kind: "column", text: "Suggestions of this version a reviewer approved." },
      { term: "Rejected", kind: "column", text: "Suggestions of this version a reviewer rejected." },
      { term: "Approved of decided", kind: "column", text: "Approved / (approved + rejected). A first look only: it depends on which suggestions reviewers chose to decide. The AI's real evaluation uses the random audit sample (see AI evidence)." },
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
      { term: "Requirement", kind: "column", text: "The regulatory obligation. First line: the section, a link to the mapping's detail page. Second line: the citation of the regulation. Third line: the start of the requirement's verbatim text (stored exactly as published, never edited)." },
      { term: "Section link", kind: "line", text: SECTION + " Click it for the full texts side by side, the AI's reasoning and the history." },
      { term: "Citation line", kind: "line", text: CITATION },
      { term: "Verbatim excerpt", kind: "line", text: "The first words of the requirement exactly as the regulation states them (the full text is on the detail page)." },
      { term: "Artifact", kind: "column", text: "The insurer's artifact the AI or a reviewer believes meets the requirement. First line: code and version. Second line: product and type. Third line: title." },
      { term: "Code and version", kind: "line", text: ARTIFACT_CODE },
      { term: "Product and type", kind: "line", text: PRODUCT + " Types: " + ARTIFACT_TYPE },
      { term: "AI", kind: "column", text: "For an AI suggestion: its confidence and the model version that made it. For other mappings: how it was created (manual, carried forward or imported) and by whom." },
      { term: "Confidence", kind: "line", text: CONFIDENCE },
      { term: "Model version", kind: "line", text: MODEL_VERSION },
      { term: "Flags", kind: "column", text: FLAGS },
      { term: "Action", kind: "column", text: "Approve or reject the pending mapping. Disabled on mappings you created (maker-checker), hidden for viewers." },
      { term: "Decision", kind: "column", text: "For decided mappings: the decision (approved or rejected), who made it and when (India time)." },
      { term: "Audit sample", kind: "filter", text: "Pending AI suggestions in the random 20% audit sample. Decide all of them, whatever they look like: the AI is evaluated on exactly these, so skipping hard ones would bias its evaluation. The queue opens here when it has items." },
      { term: "All pending", kind: "filter", text: "Every mapping waiting for a decision." },
      { term: "Approved / Rejected", kind: "filter", text: "Decided mappings (decisions are final)." },
      { term: "Counts on the tabs", kind: "badge", text: "How many mappings each tab holds." },
      { term: "Oldest first", kind: "sort", text: "In the order they were proposed." },
      { term: "Most uncertain first", kind: "sort", text: "Confidence closest to 50% first: the decisions the AI learns most from." },
      { term: "Highest confidence first", kind: "sort", text: "The AI's strongest suggestions first." },
      { term: "Decided most recently", kind: "sort", text: "For the decided tabs: the latest decisions first." },
      { term: "Approve", kind: "button", text: APPROVE_MEANING + " The comment is optional." },
      { term: "Reject", kind: "button", text: REJECT_REASON },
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
      { term: "Status badge", kind: "badge", text: "pending (waiting for a decision), approved or rejected (final)." },
      { term: "Origin badge", kind: "badge", text: "ai suggested (by the AI service), manual (proposed by a reviewer), carried forward (an earlier approved decision proposed again on a newer version) or imported." },
      { term: "Model and confidence", kind: "line", text: MODEL_VERSION + " " + CONFIDENCE },
      { term: "Conflicting figures", kind: "section", text: "Figures the AI found to differ, from its conflict flags: the artifact's value and the requirement's value, marked in yellow in both texts. If a value is written differently (e.g. fourteen for 14), the number or the word is marked; if it is not found at all, the list says so." },
      { term: "Requirement (verbatim)", kind: "section", text: "The requirement exactly as published, with its citation and section. Superseded wording is marked: a newer wording replaced it." },
      { term: "Artifact", kind: "section", text: ARTIFACT_CODE + " Below it: the product, the type and the artifact's text." },
      { term: "Why the AI suggested it", kind: "section", text: "The AI's rationale (built from the measurements that weighed most) and its flags, each with what it means." },
      { term: "History", kind: "section", text: "Every change to this mapping from the audit log, oldest first: what happened, when (India time), by whom, and for later changes the fields that changed (old -> new). The audit log is written by the database itself, so it cannot be skipped." },
      { term: "Approve", kind: "button", text: APPROVE_MEANING },
      { term: "Reject", kind: "button", text: REJECT_REASON },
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
      { term: "Requirement", kind: "column", text: "Each row is one current requirement: its section, and below it the citation of the regulation. " + CITATION },
      { term: "Product columns", kind: "column", text: "One column per product. " + PRODUCT },
      ...COVERAGE_COLOURS,
      { term: "Warning icon", kind: "icon", text: "An orange triangle on a not-applicable cell: approved mappings exist although the pair was confirmed not applicable. One of the two decisions needs another look." },
      { term: "As of", kind: "filter", text: "The date the matrix is computed for (default: today in India). It selects which artifact versions and regulations are in force; applicability decisions always reflect current knowledge." },
      { term: "Summary badges", kind: "badge", text: "How many cells have each status." },
      { term: "Cell panel", kind: "section", text: "Click a cell for its details: the status and reason, for not-applicable cells the confirmed reason and what the cell would be if it applied, the number of mappings by status, the artifacts that cover it, and the last rejection with its comment." },
    ],
    todo: [
      "Uncovered cells are the gaps: open the review queue for pending suggestions, or propose a mapping.",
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
      { term: "Overdue", kind: "badge", text: "The change has already happened (old wording replaced, or the old artifact version expired)." },
      { term: "Due soon", kind: "badge", text: "The old artifact version expires within 90 days." },
      { term: "Upcoming", kind: "badge", text: "The change is further away." },
      { term: "No end date", kind: "badge", text: "The newer version exists but the old one has no expiry date." },
      { term: "New wording", kind: "badge", text: "The regulation's text for this section was replaced; decisions on the old wording must be reassessed." },
      { term: "New artifact version", kind: "badge", text: "The artifact has a newer version; approvals of the old version must be reassessed for the new one." },
      { term: "Resolved", kind: "badge", text: "Someone already decided the new version (approved, rejected or not applicable)." },
      { term: "Header line", kind: "line", text: "The product, the citation of the regulation, and when the change takes or took effect." },
      { term: "Decided on the old version", kind: "line", text: "The earlier decision: section, artifact code and version, approved or not applicable, by whom and when." },
      { term: "Newest version", kind: "line", text: "What the decision should now be about: the current wording and the newest artifact version not yet expired, with the date it takes effect." },
      { term: "Progress", kind: "line", text: "How far the new version is: not started, pending decision (with a link to it), approved, rejected or not applicable." },
      { term: "Word diff", kind: "section", text: "What the wording change did, word by word: struck through in red = removed, underlined in green = added." },
      { term: "Open / Resolved / All", kind: "filter", text: "Items still needing a decision on the new version, items already decided, or both." },
      { term: "Urgency", kind: "filter", text: "Show only one urgency." },
      { term: "Carry forward", kind: "button", text: "Propose the earlier decision again on the newest version. It never approves anything: the new mapping is pending and another reviewer decides it. For a not-applicable decision a new reason is required, because the old one was written for the old wording. Shown while nothing exists on the new version yet." },
    ],
    todo: [
      "Work through overdue items first.",
      "Read the word diff before carrying a decision forward: if the new wording changes the obligation, review the artifact instead.",
      "Carry forward only proposes: the new record is pending. " + MAKER_CHECKER,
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
      { term: "Synthetic simulation", kind: "section", text: "A simulated reviewer works through a made-up world whose correct answers are known, round by round. It shows how the method behaves; it is not evidence about accuracy on real IRDAI text. The plan was written down before the runs and nothing was tuned afterwards." },
      { term: "order", kind: "metric", text: "The order the simulated reviewer works in: uncertainty (closest to 50% first), confidence (highest first) or random." },
      { term: "promotions", kind: "metric", text: "How many times a newly trained model replaced the one in use (it must beat it on the audit sample)." },
      { term: "held-out AP round 0 -> 6", kind: "metric", text: "Average precision on requirement families nobody reviewed, at the start and after round 6: how well the AI ranks correct pairs above wrong ones (1.0 = perfectly). Falling = learning made it worse." },
      { term: "precision 0 -> 6", kind: "metric", text: "Of the suggestions a reviewer would see, the share that are correct, at the start and at the end." },
      { term: "recall 0 -> 6", kind: "metric", text: "Of all correct pairs, the share that are suggested, at the start and at the end." },
      { term: "Brier 0 -> 6", kind: "metric", text: "The average squared gap between the AI's confidence and what is true (0 = perfect; lower is better)." },
      { term: "worst AP of any round", kind: "metric", text: "The lowest held-out average precision in any round: shows a drop even if it recovered later." },
      { term: "conflicts shown 0 -> 6 (fewest)", kind: "metric", text: "Of the held-out pairs whose figures conflict, how many are shown to reviewers at the start and at the end (in brackets: the fewest in any round). Conflicts must reach reviewers so they are rejected." },
      { term: "round", kind: "metric", text: "The simulated review round (0 = before any decision)." },
      { term: "decisions (+/-)", kind: "metric", text: "Reviewer decisions so far, with approvals (+) and rejections (-)." },
      { term: "champion", kind: "metric", text: "The model version in use after this round. " + MODEL_VERSION },
      { term: "event", kind: "metric", text: "What happened to the newly trained model: promoted, or kept back (with the rule it failed)." },
      { term: "suggested", kind: "metric", text: "How many suggestions reviewers would see this round." },
      { term: "precision", kind: "metric", text: "Of the suggestions shown, the share that are correct." },
      { term: "recall", kind: "metric", text: "Of all correct held-out pairs, the share that are shown." },
      { term: "conflicts flagged", kind: "metric", text: "Held-out conflicts shown with a mismatch flag." },
      { term: "conflicts shown", kind: "metric", text: "Held-out conflicts shown at all (for any reason)." },
      { term: "AP", kind: "metric", text: "Held-out average precision (1.0 = correct pairs always ranked first)." },
      { term: "Brier", kind: "metric", text: "Average squared gap between confidence and truth (lower is better)." },
      { term: "ECE", kind: "metric", text: "Expected calibration error: the average gap between the confidence shown and how often such suggestions are really correct (lower is better)." },
      { term: "Every round", kind: "button", text: "Opens the table of every round for that run." },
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
} satisfies Record<string, PageGuide>;

export type GuideId = keyof typeof PAGE_GUIDES;
export const GUIDE_IDS = Object.keys(PAGE_GUIDES) as GuideId[];

export function guideEntry(page: GuideId, term: string): GuideEntry | undefined {
  return (PAGE_GUIDES[page].entries as GuideEntry[]).find((entry) => entry.term === term);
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
