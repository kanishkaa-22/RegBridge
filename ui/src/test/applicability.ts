import type { components } from "../api/schema";
import applicabilityJson from "./fixtures/applicability.json";
import requirementJson from "./fixtures/requirement-reworded.json";
import { REVIEWER } from "./server";

/**
 * Applicability test data from real responses (the seed's three confirmed not-applicable decisions, and Regulation
 * 11(3) with its two wordings). Variants are copies with a few fields changed: moved onto 11(3), pending, proposed by
 * the test reviewer, or a pending withdrawal.
 */
type Decision = components["schemas"]["ApplicabilityItem"];
type Page = components["schemas"]["PageResponseApplicabilityItem"];

// JSON imports are typed loosely (strings, not the enums); the fixture test checks them against the schema
export const decisionsPage = applicabilityJson as unknown as Page;
export const requirement = requirementJson as unknown as components["schemas"]["RequirementDetail"];
export const confirmed = decisionsPage.items[0]!;

const onRequirement = (decision: Decision): Decision => ({
  ...decision,
  requirement: { ...decision.requirement!, id: requirement.id, section: requirement.section, current: true },
});

/** A confirmed not-applicable decision on 11(3) (for the first product of the real decision). */
export const confirmedHere = onRequirement(confirmed);

/** A pending not-applicable proposal on 11(3) by someone else (the seed's decisions were proposed by Reviewer A, the
 * test user, so the proposer is changed to Reviewer B). */
export const pendingByOther: Decision = {
  ...onRequirement(confirmed), id: "7a1e0c55-0000-4c4c-8d8d-0000000000a1", status: "pending", active: false,
  reviewer: null, reviewedAt: null, reviewComment: null,
  createdBy: { id: "0b4b4b5e-bbbb-4c4c-8d8d-00000000000b", name: "Synthetic Reviewer B" },
};

/** The same, proposed by the test reviewer (maker-checker: they can't decide it). */
export const pendingByMe: Decision = {
  ...pendingByOther, id: "7a1e0c55-0000-4c4c-8d8d-0000000000a2", createdBy: { id: REVIEWER.id, name: REVIEWER.displayName },
};

/** A pending withdrawal of the confirmed decision, and the decision pointing at it. */
export const withdrawal: Decision = {
  ...pendingByOther, id: "7a1e0c55-0000-4c4c-8d8d-0000000000a3", kind: "withdrawal", supersedesId: confirmedHere.id,
  reason: "The product now covers this case.",
};
export const confirmedWithWithdrawal: Decision = { ...confirmedHere, withdrawal: { id: withdrawal.id, status: "pending" } };

export const pageOf = (items: Decision[]): Page => ({ ...decisionsPage, items, totalItems: items.length, totalPages: 1 });
