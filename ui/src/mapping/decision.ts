import type { components } from "../api/schema";
import type { Me } from "../auth/AuthProvider";
import { can } from "../auth/permissions";

export type MappingItem = components["schemas"]["MappingQueueItem"];

/**
 * Whether this user may approve or reject this mapping, and if not, why (shown next to the disabled buttons). The
 * server checks the same and more (403, 409); this only avoids offering what will be refused.
 */
export function decisionBlock(user: Me | null | undefined, mapping: Pick<MappingItem, "status" | "createdById">):
  | { allowed: true }
  | { allowed: false; reason: string; showButtons: boolean } {
  if (!user || !can(user.role, "review")) {
    return { allowed: false, reason: "Only reviewers and admins decide mappings.", showButtons: false };
  }
  if (mapping.status !== "pending") {
    return { allowed: false, reason: `Already ${mapping.status}: decisions are final.`, showButtons: false };
  }
  if (mapping.createdById && mapping.createdById === user.id) {
    return {
      allowed: false,
      reason: "You created this mapping, so another reviewer must decide it (maker-checker).",
      showButtons: true,
    };
  }
  return { allowed: true };
}
