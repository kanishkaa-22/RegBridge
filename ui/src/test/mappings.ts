import type { components } from "../api/schema";
import approvedHistoryJson from "./fixtures/mapping-approved-history.json";
import approvedJson from "./fixtures/mappings-approved.json";
import artifactJson from "./fixtures/artifact-conflict.json";
import conflictHistoryJson from "./fixtures/mapping-conflict-history.json";
import conflictJson from "./fixtures/mapping-conflict.json";
import pendingJson from "./fixtures/mappings-pending.json";
import { REVIEWER } from "./server";

/**
 * Test data from real responses (regbridge_dev, captured by scripts/capture-fixtures.mjs and checked against
 * openapi.json by fixtures.test.ts). Variants (an audit item, one's own mapping) are copies of real items with one
 * field changed, so they keep the real shape.
 */
export type MappingItem = components["schemas"]["MappingQueueItem"];
type Page = components["schemas"]["PageResponseMappingQueueItem"];
type History = components["schemas"]["MappingHistory"];
type Artifact = components["schemas"]["ArtifactDetail"];

// JSON imports are typed loosely (strings, not the enums); the fixture test checks them against the schema
export const pendingPage = pendingJson as unknown as Page;
export const approvedPage = approvedJson as unknown as Page;
export const conflict = conflictJson as unknown as MappingItem;
export const conflictHistory = conflictHistoryJson as unknown as History;
export const conflictArtifact = artifactJson as unknown as Artifact;
export const approved = approvedPage.items[0]!;
export const approvedHistory = approvedHistoryJson as unknown as History;

/** A pending AI suggestion without flags (the first one in the real queue). */
export const plain = pendingPage.items.find((item) => item.flags.length === 0)!;

/** A real item in the audit sample (the seed has none: the AI service flags them in new runs). */
export const auditItem = (): MappingItem => ({
  ...conflict,
  flags: ["audit: random sample for evaluation", ...conflict.flags],
});

/** A real item as if the logged-in reviewer had created it (manual mapping). */
export const ownMapping = (): MappingItem => ({
  ...plain,
  origin: "manual",
  confidence: null,
  createdById: REVIEWER.id,
  createdByName: REVIEWER.displayName,
  rationale: null,
  suggestion: null,
  flags: [],
  note: "Covers it.",
});

export function page(items: MappingItem[], totalItems = items.length): Page {
  return { items, page: 0, size: 20, totalItems, totalPages: Math.max(1, Math.ceil(totalItems / 20)), hasNext: false,
    sort: ["createdAt,asc", "id,asc"] };
}
