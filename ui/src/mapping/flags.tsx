import { Badge, Group } from "@mantine/core";
import { Term } from "../help/PageGuide";
import type { GuideId } from "../help/pageGuides";
import { parseConflict } from "./conflicts";

export type FlagCategory = "conflict" | "audit" | "exploration" | "scope" | "other";

/** What a flag is about, for colour and wording. */
export function flagCategory(flag: string): FlagCategory {
  if (parseConflict(flag) || flag.startsWith("number_mismatch") || flag.includes("_mismatch:")) {
    return "conflict";
  }
  if (flag.startsWith("audit")) {
    return "audit";
  }
  if (flag.startsWith("exploration")) {
    return "exploration";
  }
  if (flag.startsWith("possible_")) {
    return "scope";
  }
  return "other";
}

/** term = the badge type's entry in the page guides */
const LOOK: Record<FlagCategory, { color: string; label: string; hint: string; term: string }> = {
  conflict: { color: "red", label: "Conflict", hint: "The figures differ: an artifact that conflicts is rejected.", term: "Conflict flag" },
  audit: { color: "blue", label: "Audit sample", hint: "Random sample for evaluating the AI: please decide these first.", term: "Audit flag" },
  exploration: { color: "grape", label: "Exploration", hint: "Below the usual threshold, shown so the AI can learn.", term: "Exploration flag" },
  scope: { color: "orange", label: "Scope", hint: "The requirement may not apply here.", term: "Scope flag" },
  other: { color: "gray", label: "Note", hint: "", term: "Note flag" },
};

export function flagLook(flag: string) {
  return LOOK[flagCategory(flag)];
}

/**
 * The flags as coloured badges, conflicts and audit first. Hover, focus or tap shows what the badge type means and the
 * flag's full text.
 */
export function FlagBadges({ flags, page }: { flags: readonly string[]; page: GuideId }) {
  if (flags.length === 0) {
    return null;
  }
  const order: FlagCategory[] = ["conflict", "audit", "scope", "exploration", "other"];
  const sorted = [...flags].sort((a, b) => order.indexOf(flagCategory(a)) - order.indexOf(flagCategory(b)));
  return (
    <Group gap={4}>
      {sorted.map((flag) => {
        const look = flagLook(flag);
        return (
          <Term key={flag} page={page} term={look.term} detail={flag} badge>
            <Badge color={look.color} variant="light" size="sm" aria-label={`${look.label}: ${flag}`}>
              {look.label}
            </Badge>
          </Term>
        );
      })}
    </Group>
  );
}
