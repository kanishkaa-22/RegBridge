/**
 * Conflicting figures from the AI's flags, e.g. "number_mismatch: 15 days vs 14 days": the artifact's value comes
 * first, the requirement's second (ai-service flags.py); unit_mismatch adds the duty in brackets, e.g.
 * "unit_mismatch: 2 working days vs 48 hours (report the claim)". The values are normalised by the AI service, so
 * the texts may write them differently ("fifteen (15) days"): findValue tries the exact value, then its number, then
 * the number in words.
 * Plain string work, no regular expressions.
 */
export const CONFLICT_KINDS = ["number_mismatch", "unit_mismatch", "amount_mismatch", "percentage_mismatch"] as const;

export interface Conflict {
  kind: (typeof CONFLICT_KINDS)[number];
  artifactValue: string;
  requirementValue: string;
}

export function parseConflict(flag: string): Conflict | null {
  const colon = flag.indexOf(": ");
  if (colon < 0) {
    return null;
  }
  const kind = flag.slice(0, colon) as Conflict["kind"];
  if (!CONFLICT_KINDS.includes(kind)) {
    return null;
  }
  let rest = flag.slice(colon + 2).trim();
  if (rest.endsWith(")") && rest.lastIndexOf(" (") > 0) {
    rest = rest.slice(0, rest.lastIndexOf(" ("));
  }
  const vs = rest.indexOf(" vs ");
  if (vs <= 0) {
    return null;
  }
  const artifactValue = rest.slice(0, vs).trim();
  const requirementValue = rest.slice(vs + 4).trim();
  return artifactValue && requirementValue ? { kind, artifactValue, requirementValue } : null;
}

export type Range = [start: number, end: number];

const isDigit = (c: string | undefined) => c !== undefined && c >= "0" && c <= "9";

/** Every occurrence of needle (ignoring case), optionally only as a whole number (not inside 115 or 15.5). */
function occurrences(text: string, needle: string, wholeNumber: boolean): Range[] {
  const ranges: Range[] = [];
  if (!needle) {
    return ranges;
  }
  const haystack = text.toLowerCase();
  const target = needle.toLowerCase();
  let from = 0;
  for (;;) {
    const at = haystack.indexOf(target, from);
    if (at < 0) {
      return ranges;
    }
    const end = at + target.length;
    const before = text[at - 1];
    const after = text[end];
    const separatedBefore = !isDigit(before) && before !== "." && before !== ",";
    const separatedAfter = !isDigit(after) && !(after === "." && isDigit(text[end + 1])) && !(after === "," && isDigit(text[end + 1]));
    if (!wholeNumber || (separatedBefore && separatedAfter)) {
      ranges.push([at, end]);
    }
    from = end;
  }
}

/** The leading number of a value: "15 days" -> "15", "10%" -> "10", "2 lakh" -> "2", "1,50,000" -> "1,50,000". */
export function leadingNumber(value: string): string {
  let end = 0;
  while (end < value.length && (isDigit(value[end]) || ((value[end] === "." || value[end] === ",") && isDigit(value[end + 1])))) {
    end++;
  }
  return value.slice(0, end);
}

const ONES = ["zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
  "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"];
const TENS = ["", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"];

/** A whole number from 0 to 999 in English words ("21" -> "twenty-one"); null otherwise. */
export function numberInWords(digits: string): string | null {
  if (digits === "" || digits.length > 3 || [...digits].some((c) => !isDigit(c))) {
    return null;
  }
  const n = Number(digits);
  const below100 = (m: number): string =>
    m < 20 ? ONES[m]! : TENS[Math.floor(m / 10)]! + (m % 10 ? "-" + ONES[m % 10]! : "");
  if (n < 100) {
    return below100(n);
  }
  return ONES[Math.floor(n / 100)]! + " hundred" + (n % 100 ? " and " + below100(n % 100) : "");
}

const isLetter = (c: string | undefined) => c !== undefined && c.toLowerCase() !== c.toUpperCase();

/** Every occurrence of a word or phrase as whole words (not inside "fourteenth"); a hyphen may also be a space. */
function wordOccurrences(text: string, words: string): Range[] {
  const ranges: Range[] = [];
  for (const variant of new Set([words, words.split("-").join(" ")])) {
    for (const [start, end] of occurrences(text, variant, false)) {
      if (!isLetter(text[start - 1]) && !isLetter(text[end])) {
        ranges.push([start, end]);
      }
    }
  }
  return ranges;
}

/**
 * Where a value appears in a text: the exact value if it is there; else its number as a whole number; else that
 * number in words ("14 days" is found as "fourteen" in "within fourteen days").
 */
export function findValue(text: string, value: string): { ranges: Range[]; exact: boolean } {
  const exact = occurrences(text, value, isDigit(value[0]));
  if (exact.length > 0) {
    return { ranges: exact, exact: true };
  }
  const number = leadingNumber(value);
  const asDigits = number ? occurrences(text, number, true) : [];
  if (asDigits.length > 0) {
    return { ranges: asDigits, exact: false };
  }
  const words = numberInWords(number);
  return { ranges: words ? wordOccurrences(text, words) : [], exact: false };
}

/** Overlapping or touching ranges merged, in order. */
export function mergeRanges(ranges: Range[]): Range[] {
  const sorted = [...ranges].sort((a, b) => a[0] - b[0]);
  const merged: Range[] = [];
  for (const range of sorted) {
    const last = merged[merged.length - 1];
    if (last && range[0] <= last[1]) {
      last[1] = Math.max(last[1], range[1]);
    } else {
      merged.push([range[0], range[1]]);
    }
  }
  return merged;
}
