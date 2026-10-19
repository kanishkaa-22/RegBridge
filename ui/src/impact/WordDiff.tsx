import { Text } from "@mantine/core";
import type { components } from "../api/schema";

type Part = NonNullable<components["schemas"]["ImpactItem"]["wording"]>["diff"][number];

/**
 * Old and new wording in one text, word by word (the backend's diff): deleted words struck through in red, inserted
 * words underlined in green, so a reviewer sees exactly what changed (e.g. "fifteen" -> "fourteen").
 */
export function WordDiff({ diff }: { diff: readonly Part[] }) {
  return (
    <Text size="sm" style={{ whiteSpace: "pre-wrap" }}>
      {diff.map((part, index) =>
        part.op === "delete" ? (
          // a small gap, so a replaced word ("fifteen" -> "fourteen") doesn't run into its replacement
          <del key={index} title="removed"
            style={{ color: "var(--mantine-color-red-8)", background: "var(--mantine-color-red-0)", marginRight: 3 }}>
            {part.text}
          </del>
        ) : part.op === "insert" ? (
          <ins key={index} title="added" style={{ color: "var(--mantine-color-green-9)", background: "var(--mantine-color-green-0)" }}>
            {part.text}
          </ins>
        ) : (
          <span key={index}>{part.text}</span>
        ),
      )}
    </Text>
  );
}
