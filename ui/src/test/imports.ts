import type { components } from "../api/schema";
import pendingJson from "./fixtures/import-pending.json";
import { REVIEWER } from "./server";

/**
 * The upload's answer (POST /api/documents is a write, which the fixture capture never does): a DocumentItem built
 * from the real batch's document; fixtures.test.ts checks it against its schema like the captured ones.
 */
const pending = pendingJson as unknown as components["schemas"]["ImportBatchDetail"];

export const uploaded: components["schemas"]["DocumentItem"] = {
  ...pending.document!, retrievedAt: "2026-10-19T18:30:00Z", createdAt: pending.createdAt,
  uploadedBy: { id: REVIEWER.id, name: REVIEWER.displayName }, batches: [], synthetic: true,
  // the demo amendment is plain text: one page with its own text
  textLayerPages: 1, ocrPages: 0,
};
