/**
 * The simulation report (ai-service/simulation-output/simulation.md) as data, for the "AI learning evidence" page.
 * Only what that report uses: headings (#, ##, ###), paragraphs, tables, collapsible <details><summary>...</summary>
 * sections, and inline **bold**, `code` and _italic_. Anything else stays plain text. The page draws these blocks as
 * React elements, so no HTML from the file ever reaches the page as HTML (and the CSP stays strict). Plain string
 * work, no regular expressions.
 */
export type Inline =
  | { kind: "text"; text: string }
  | { kind: "code"; text: string }
  | { kind: "bold"; children: Inline[] }
  | { kind: "italic"; children: Inline[] };

export type Block =
  | { kind: "heading"; level: 1 | 2 | 3; content: Inline[] }
  | { kind: "paragraph"; content: Inline[] }
  | { kind: "table"; header: Inline[][]; rows: Inline[][][] }
  | { kind: "details"; summary: string; blocks: Block[] };

const DETAILS_START = "<details><summary>";
const SUMMARY_END = "</summary>";
const DETAILS_END = "</details>";

const isSpace = (c: string | undefined) => c === undefined || c === " ";
const isPunctuation = (c: string | undefined) => c !== undefined && ".,;:!?)".includes(c);

/** Inline formatting: **bold**, `code`, _italic_ (only at word edges, so snake_case stays text). */
export function parseInline(text: string): Inline[] {
  const out: Inline[] = [];
  let plain = "";
  const flush = () => {
    if (plain) {
      out.push({ kind: "text", text: plain });
      plain = "";
    }
  };
  let i = 0;
  while (i < text.length) {
    if (text.startsWith("**", i)) {
      const end = text.indexOf("**", i + 2);
      if (end > i + 2) {
        flush();
        out.push({ kind: "bold", children: parseInline(text.slice(i + 2, end)) });
        i = end + 2;
        continue;
      }
    }
    if (text[i] === "`") {
      const end = text.indexOf("`", i + 1);
      if (end > i + 1) {
        flush();
        out.push({ kind: "code", text: text.slice(i + 1, end) });
        i = end + 1;
        continue;
      }
    }
    if (text[i] === "_" && isSpace(text[i - 1])) {
      let end = text.indexOf("_", i + 1);
      while (end > 0 && !(isSpace(text[end + 1]) || isPunctuation(text[end + 1]))) {
        end = text.indexOf("_", end + 1);
      }
      if (end > i + 1) {
        flush();
        out.push({ kind: "italic", children: parseInline(text.slice(i + 1, end)) });
        i = end + 1;
        continue;
      }
    }
    plain += text[i];
    i++;
  }
  flush();
  return out;
}

function cells(line: string): string[] {
  let row = line.trim();
  if (row.startsWith("|")) {
    row = row.slice(1);
  }
  if (row.endsWith("|")) {
    row = row.slice(0, -1);
  }
  return row.split("|").map((cell) => cell.trim());
}

const isSeparator = (line: string) => cells(line).every((cell) => cell.length > 0 && [...cell].every((c) => c === "-" || c === ":"));

export function parseReport(markdown: string): Block[] {
  return parseLines(markdown.split("\n").map((line) => (line.endsWith("\r") ? line.slice(0, -1) : line)));
}

function parseLines(lines: string[]): Block[] {
  const blocks: Block[] = [];
  let paragraph: string[] = [];
  const endParagraph = () => {
    if (paragraph.length > 0) {
      blocks.push({ kind: "paragraph", content: parseInline(paragraph.join(" ")) });
      paragraph = [];
    }
  };
  let i = 0;
  while (i < lines.length) {
    const line = lines[i]!;
    const trimmed = line.trim();
    if (trimmed === "") {
      endParagraph();
      i++;
    } else if (trimmed.startsWith(DETAILS_START) && trimmed.includes(SUMMARY_END)) {
      endParagraph();
      const summary = trimmed.slice(DETAILS_START.length, trimmed.indexOf(SUMMARY_END));
      let end = i + 1;
      while (end < lines.length && lines[end]!.trim() !== DETAILS_END) {
        end++;
      }
      blocks.push({ kind: "details", summary, blocks: parseLines(lines.slice(i + 1, end)) });
      i = end + 1;
    } else if (trimmed.startsWith("#")) {
      endParagraph();
      let level = 0;
      while (trimmed[level] === "#") {
        level++;
      }
      if (level <= 3 && trimmed[level] === " ") {
        blocks.push({ kind: "heading", level: level as 1 | 2 | 3, content: parseInline(trimmed.slice(level + 1)) });
      } else {
        paragraph.push(trimmed);
      }
      i++;
    } else if (trimmed.startsWith("|") && i + 1 < lines.length && isSeparator(lines[i + 1]!)) {
      endParagraph();
      const header = cells(trimmed).map(parseInline);
      const rows: Inline[][][] = [];
      i += 2;
      while (i < lines.length && lines[i]!.trim().startsWith("|")) {
        rows.push(cells(lines[i]!).map(parseInline));
        i++;
      }
      blocks.push({ kind: "table", header, rows });
    } else {
      paragraph.push(trimmed);
      i++;
    }
  }
  endParagraph();
  return blocks;
}
