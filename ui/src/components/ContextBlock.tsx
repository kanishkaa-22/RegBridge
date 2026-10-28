import { Box, Text } from "@mantine/core";
import type { components } from "../api/schema";
import { Term } from "../help/PageGuide";
import type { GuideId } from "../help/pageGuides";

type Piece = components["schemas"]["ContextPiece"];

const KIND_WORDS: Record<string, string> = { chapter: "", heading: " heading", refers_to: " refers to", lead_in: " lead-in" };

/** Where a piece comes from, in words: "Chapter II", "Para 3 heading", "Para 3 lead-in"; a side heading is "Heading". */
export function pieceLabel(piece: Piece): string {
  return piece.label === "Heading" ? "Heading" : `${piece.label ?? ""}${KIND_WORDS[piece.kind ?? ""] ?? ""}`;
}

/**
 * A requirement's context: the words printed around its text that it needs (headings, cross-references, lead-ins).
 * Shown above the text, greyed out and labelled, never as part of it. compact: one line, for lists.
 */
export function ContextBlock({ context, page, compact = false }: { context: Piece[]; page: GuideId; compact?: boolean }) {
  if (context.length === 0) {
    return null;
  }
  if (compact) {
    return (
      <Text size="xs" c="dimmed">
        <Term page={page} term="Context">Context</Term>: {context.map((piece) => piece.text).join(" / ")}
      </Text>
    );
  }
  return (
    <Box mb={6}>
      <Text size="xs" c="dimmed">
        <Term page={page} term="Context">Context (not part of the requirement's text)</Term>
      </Text>
      {context.map((piece, index) => (
        <Text key={index} size="xs" c="dimmed">
          <b>{pieceLabel(piece)}:</b> {piece.text}
        </Text>
      ))}
    </Box>
  );
}
