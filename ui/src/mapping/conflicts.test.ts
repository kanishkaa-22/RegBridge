import { describe, expect, it } from "vitest";
import { findValue, leadingNumber, mergeRanges, numberInWords, parseConflict } from "./conflicts";

describe("parseConflict", () => {
  it("reads the artifact's value first and the requirement's second", () => {
    expect(parseConflict("number_mismatch: 15 days vs 14 days")).toEqual({
      kind: "number_mismatch", artifactValue: "15 days", requirementValue: "14 days",
    });
    expect(parseConflict("percentage_mismatch: 12.5% vs 10%")).toMatchObject({ artifactValue: "12.5%", requirementValue: "10%" });
    expect(parseConflict("amount_mismatch: 2 lakh vs 1,50,000")).toMatchObject({ requirementValue: "1,50,000" });
  });

  it("drops the duty in brackets of a unit mismatch", () => {
    expect(parseConflict("unit_mismatch: 2 working days vs 48 hours (report the claim)")).toEqual({
      kind: "unit_mismatch", artifactValue: "2 working days", requirementValue: "48 hours",
    });
  });

  it("ignores flags that are not conflicts or not in the format", () => {
    expect(parseConflict("audit: random sample for evaluation")).toBeNull();
    expect(parseConflict("possible_exclusion: Regulation 6(1) excludes motor")).toBeNull();
    expect(parseConflict("number_mismatch: 15 days")).toBeNull();
    expect(parseConflict("number_mismatch 15 days vs 14 days")).toBeNull();
    expect(parseConflict("number_mismatch:  vs 14 days")).toBeNull();
    expect(parseConflict("")).toBeNull();
  });
});

describe("findValue", () => {
  it("finds the exact value, ignoring case, every time it occurs", () => {
    const text = "Resolve within 15 Days. Escalate after 15 days.";
    expect(findValue(text, "15 days")).toEqual({ ranges: [[15, 22], [39, 46]], exact: true });
  });

  it("falls back to the number as a whole number when the wording differs", () => {
    const text = "within fifteen (15) working days";
    expect(findValue(text, "15 days")).toEqual({ ranges: [[16, 18]], exact: false });
  });

  it("never matches a number inside a larger one", () => {
    expect(findValue("within 115 days or 15.5 days", "15 days").ranges).toEqual([]);
    expect(findValue("pay 1,50,000 or 50,000", "50,000").ranges).toEqual([[16, 22]]);
    expect(findValue("10% or 110%", "10%").ranges).toEqual([[0, 3]]);
  });

  it("then tries the number in words, as whole words", () => {
    const text = "The insurer shall resolve every grievance within fourteen days of its receipt.";
    const at = text.indexOf("fourteen");
    expect(findValue(text, "14 days")).toEqual({ ranges: [[at, at + "fourteen".length]], exact: false });
    expect(findValue("within Twenty-one days or twenty one days", "21 days").ranges).toEqual([[7, 17], [26, 36]]);
    expect(findValue("on the fourteenth day", "14 days").ranges).toEqual([]);
    expect(findValue("fifteen days", "1,500 days").ranges).toEqual([]);
  });

  it("finds nothing when the value is not there", () => {
    expect(findValue("no figures here", "14 days")).toEqual({ ranges: [], exact: false });
  });
});

describe("helpers", () => {
  it("takes the leading number", () => {
    expect(leadingNumber("15 days")).toBe("15");
    expect(leadingNumber("12.5%")).toBe("12.5");
    expect(leadingNumber("1,50,000")).toBe("1,50,000");
    expect(leadingNumber("days 15")).toBe("");
  });

  it("writes numbers in words", () => {
    expect(["0", "7", "14", "20", "21", "99", "100", "115", "999"].map(numberInWords)).toEqual([
      "zero", "seven", "fourteen", "twenty", "twenty-one", "ninety-nine", "one hundred", "one hundred and fifteen",
      "nine hundred and ninety-nine",
    ]);
    expect(numberInWords("1000")).toBeNull();
    expect(numberInWords("12.5")).toBeNull();
    expect(numberInWords("")).toBeNull();
  });

  it("merges overlapping ranges", () => {
    expect(mergeRanges([[5, 9], [0, 3], [8, 12], [12, 14]])).toEqual([[0, 3], [5, 14]]);
    expect(mergeRanges([])).toEqual([]);
  });
});
