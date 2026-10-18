import type { components } from "../api/schema";

export type Role = components["schemas"]["Me"]["role"];

/**
 * What the UI offers to whom: a mirror of the backend's AccessRules, only to show or hide buttons and pages. The
 * server decides every request anyway (and answers 403 access-denied), so a mistake here can hide a button but
 * never open a door.
 */
export type Action =
  | "read" // browse, reports, histories, API docs
  | "review" // approve / reject / create mappings, applicability, imports
  | "admin" // users, service accounts, API keys
  | "changeOwnPassword";

const ALLOWED: Record<Action, readonly Role[]> = {
  read: ["viewer", "reviewer", "admin"],
  review: ["reviewer", "admin"],
  admin: ["admin"],
  changeOwnPassword: ["viewer", "reviewer", "admin"],
};

export function can(role: Role | null | undefined, action: Action): boolean {
  return role != null && ALLOWED[action].includes(role);
}
