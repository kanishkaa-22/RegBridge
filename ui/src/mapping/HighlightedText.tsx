import { Text } from "@mantine/core";
import { mergeRanges, type Range } from "./conflicts";

/**
 * A text with some ranges marked (<mark>, the browser's highlight). Verbatim regulation text stays exactly as stored:
 * only wrapped, never changed; line breaks are kept.
 */
export function HighlightedText({ text, ranges, label }: { text: string; ranges: Range[]; label?: string }) {
  const parts: React.ReactNode[] = [];
  let at = 0;
  mergeRanges(ranges).forEach(([start, end], index) => {
    if (start > at) {
      parts.push(text.slice(at, start));
    }
    parts.push(
      <mark key={index} title={label}>
        {text.slice(start, end)}
      </mark>,
    );
    at = end;
  });
  if (at < text.length) {
    parts.push(text.slice(at));
  }
  return (
    <Text size="sm" style={{ whiteSpace: "pre-wrap" }}>
      {parts}
    </Text>
  );
}
