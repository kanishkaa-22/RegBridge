import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * The counterpart of the backend's SourceHygieneTest: no invisible or control characters in the UI's own files
 * (byte-order mark, zero-width and no-break spaces, bidi controls, other control characters except tab and line
 * breaks). Tools have slipped such characters into files before. Code points, not literal characters, below.
 */
const FORBIDDEN = new Set([
  0xfeff, 0x200b, 0x200c, 0x200d, 0x2060, 0x00a0, 0x202f, 0x2007, 0x202a, 0x202b, 0x202c, 0x202d, 0x202e, 0x2066,
  0x2067, 0x2068, 0x2069, 0x200e, 0x200f, 0x061c,
]);
const ALLOWED_CONTROLS = new Set([0x09, 0x0a, 0x0d]);

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) {
      return sources(path);
    }
    return /\.(ts|tsx|mjs|js|html|css|json)$/.test(name) && name !== "schema.d.ts" ? [path] : [];
  });
}

export function findings(text: string): { line: number; column: number; codePoint: number }[] {
  const found: { line: number; column: number; codePoint: number }[] = [];
  let line = 1;
  let column = 1;
  for (const character of text) {
    const codePoint = character.codePointAt(0)!;
    if (FORBIDDEN.has(codePoint) || (codePoint < 0x20 && !ALLOWED_CONTROLS.has(codePoint)) || codePoint === 0x7f) {
      found.push({ line, column, codePoint });
    }
    if (codePoint === 0x0a) {
      line++;
      column = 1;
    } else {
      column++;
    }
  }
  return found;
}

describe("source hygiene", () => {
  it("finds invisible characters (and accepts ordinary text)", () => {
    expect(findings("plain text\n\tindented")).toEqual([]);
    expect(findings(`a${String.fromCodePoint(0x200b)}b`)).toEqual([{ line: 1, column: 2, codePoint: 0x200b }]);
    expect(findings(`x\n${String.fromCodePoint(0xfeff)}`)).toEqual([{ line: 2, column: 1, codePoint: 0xfeff }]);
    expect(findings(String.fromCodePoint(0x07))).toHaveLength(1);
  });

  it("the source files only matches the file types it should", () => {
    const pattern = /\.(ts|tsx|mjs|js|html|css|json)$/;
    expect(["a.ts", "b.tsx", "c.mjs", "index.html", "x.json"].every((name) => pattern.test(name))).toBe(true);
    expect(["a.png", "b.ts.bak", "README", "a.tsx~"].some((name) => pattern.test(name))).toBe(false);
  });

  it("no UI source file contains one", () => {
    const root = join(__dirname, "..", "..");
    const files = [...sources(join(root, "src")), ...sources(join(root, "scripts")),
      ...["index.html", "vite.config.ts", "eslint.config.js", "package.json", "tsconfig.json"].map((f) => join(root, f))];
    const problems = files.flatMap((file) =>
      findings(readFileSync(file, "utf-8")).map(
        (f) => `${relative(root, file)}:${f.line}:${f.column} U+${f.codePoint.toString(16).toUpperCase().padStart(4, "0")}`,
      ),
    );
    expect(problems).toEqual([]);
  });
});
