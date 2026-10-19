import type { components } from "../api/schema";
import { REVIEWER } from "./server";

export type MappingItem = components["schemas"]["MappingQueueItem"];

export const AI_SERVICE_ID = "72bda4cd-8b65-54ca-a88c-f2beef0eb6dc";
export const CONFLICT_ID = "1c81ca74-bc64-520e-98ef-88edd82af1c1";
export const PLAIN_ID = "2baef2c1-dcb3-58c4-84e4-30fd14b16496";
export const OWN_ID = "3c3c3c3c-0000-4000-8000-00000000003c";
export const ARTIFACT_ID = "a1a1a1a1-0000-4000-8000-0000000000a1";

export const REQUIREMENT_TEXT =
  "[FICTITIOUS TEXT FOR TESTING] The insurer shall resolve every grievance within fourteen days of its receipt.";
export const ARTIFACT_TEXT = "Grievances: resolve within 15 days of receipt; if rejected, give reasons.";

export function mapping(overrides: Partial<MappingItem> = {}): MappingItem {
  return {
    id: PLAIN_ID,
    status: "pending",
    origin: "ai_suggested",
    confidence: 0.62,
    reviewerName: null,
    reviewedAt: null,
    comment: null,
    requirement: {
      id: "87f86f8d-d329-5507-b51e-403e6c048810",
      regulationCitation: "SYN-IRA/REG/2025/03",
      section: "Regulation 11(3)",
      verbatimText: REQUIREMENT_TEXT,
      current: true,
    },
    artifact: { id: ARTIFACT_ID, productCode: "SYN-CGL", type: "form", code: "CGL-G02", version: 1, title: "Grievance wording" },
    synthetic: true,
    createdByName: "Synthetic AI service",
    createdById: AI_SERVICE_ID,
    note: null,
    carriedForwardFrom: null,
    rationale: "Both describe resolving grievances within a deadline.",
    flags: [],
    suggestion: { runId: "1c963ffd-35d6-5461-98de-c637a4eaa5c2", model: "regbridge-ranker", modelVersion: "0+cold.bge-small.f1" },
    ...overrides,
  };
}

export const conflictMapping = () =>
  mapping({ id: CONFLICT_ID, flags: ["audit: random sample for evaluation", "number_mismatch: 15 days vs 14 days"] });
export const ownMapping = () =>
  mapping({ id: OWN_ID, origin: "manual", confidence: null, createdById: REVIEWER.id, createdByName: REVIEWER.displayName,
    rationale: null, suggestion: null, note: "Covers it." });

export function page(items: MappingItem[], totalItems = items.length) {
  return { items, page: 0, size: 20, totalItems, totalPages: Math.max(1, Math.ceil(totalItems / 20)), hasNext: false, sort: [] };
}
