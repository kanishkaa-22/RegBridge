import type { components } from "../api/schema";
import apiKeysJson from "./fixtures/admin-api-keys.json";
import serviceAccountsJson from "./fixtures/admin-service-accounts.json";
import historyJson from "./fixtures/admin-user-history.json";
import usersJson from "./fixtures/admin-users.json";

/**
 * Administration test data from real responses (the seed's accounts, captured as the seed admin, reads only). The
 * answers that carry a secret come from writes, which the capture never does: they are built from a real item, and
 * fixtures.test.ts checks them against their schemas like the captured ones.
 */
type UserItem = components["schemas"]["UserAdminItem"];
type UserPage = components["schemas"]["PageResponseUserAdminItem"];
type KeyPage = components["schemas"]["PageResponseApiKeyItem"];

// JSON imports are typed loosely (strings, not the enums); the fixture test checks them against the schema
export const usersPage = usersJson as unknown as UserPage;
export const serviceAccountsPage = serviceAccountsJson as unknown as UserPage;
export const apiKeysPage = apiKeysJson as unknown as KeyPage;
export const userHistory = historyJson as unknown as components["schemas"]["UserHistory"];

const byEmail = (email: string) => usersPage.items.find((user) => user.email === email)!;
export const seeder = byEmail("seed-bot@regbridge.local");
export const reviewerA = byEmail("reviewer.a@regbridge.local");
export const reviewerC = byEmail("reviewer.c@regbridge.local"); // inactive in the seed
export const aiService = byEmail("ai-service@regbridge.local");

/** Reviewer A, locked after wrong passwords (a variant: lockedUntil set). */
export const lockedReviewer: UserItem = { ...reviewerA, locked: true, lockedUntil: "2026-10-20T06:15:00Z" };

export const TEMPORARY_PASSWORD = "Tmp-7fQx2LmN9pRs4vWc";
export const NEW_API_KEY = "rbk_newkey00001_Secret-part-shown-once-0123456789abcdefgh";

export const createdUser: components["schemas"]["UserWithTemporaryPassword"] = {
  user: { ...reviewerA, id: "0b4b4b5e-1111-4c4c-8d8d-000000000001", email: "reviewer.d@example.in",
    displayName: "Reviewer D", mustChangePassword: true, passwordChangedAt: null },
  temporaryPassword: TEMPORARY_PASSWORD,
};

export const createdKey: components["schemas"]["Created"] = {
  apiKey: NEW_API_KEY,
  key: { ...apiKeysPage.items[0]!, id: "0b4b4b5e-2222-4c4c-8d8d-000000000002", keyId: "newkey00001", label: "laptop",
    revokedAt: null, revokedByName: null, status: "active" },
};
