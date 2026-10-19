import { Badge, Group, Tooltip } from "@mantine/core";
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

const LOOK: Record<FlagCategory, { color: string; label: string; hint: string }> = {
  conflict: { color: "red", label: "Conflict", hint: "The figures differ: an artifact that conflicts is rejected." },
  audit: { color: "blue", label: "Audit sample", hint: "Random sample for evaluating the AI: please decide these first." },
  exploration: { color: "grape", label: "Exploration", hint: "Below the usual threshold, shown so the AI can learn." },
  scope: { color: "orange", label: "Scope", hint: "The requirement may not apply here." },
  other: { color: "gray", label: "Note", hint: "" },
};

export function flagLook(flag: string) {
  return LOOK[flagCategory(flag)];
}

/** The flags as coloured badges; the full text is in the tooltip. Conflicts and audit first. */
export function FlagBadges({ flags }: { flags: readonly string[] }) {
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
          <Tooltip key={flag} label={flag} multiline w={320} withinPortal>
            <Badge color={look.color} variant="light" size="sm" aria-label={`${look.label}: ${flag}`}>
              {look.label}
            </Badge>
          </Tooltip>
        );
      })}
    </Group>
  );
}
