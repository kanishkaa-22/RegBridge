import { describe, expect, it } from "vitest";
import { can } from "../auth/permissions";
import { characterCount, passwordChecks } from "../pages/ChangePasswordPage";
import { formatDate, formatDateTime } from "./format";

describe("permissions (a mirror of the backend's AccessRules, for showing buttons only)", () => {
  it("lets reviewers and admins review, only admins administer, every person read", () => {
    expect(["viewer", "reviewer", "admin", "service"].map((role) => can(role as never, "review"))).toEqual([
      false, true, true, false,
    ]);
    expect(can("admin", "admin")).toBe(true);
    expect(can("reviewer", "admin")).toBe(false);
    expect(can("viewer", "read")).toBe(true);
    expect(can("service", "read")).toBe(false);
    expect(can("service", "changeOwnPassword")).toBe(false);
    expect(can(null, "read")).toBe(false);
  });
});

describe("dates in India time", () => {
  it("shows UTC timestamps as IST", () => {
    expect(formatDateTime("2026-10-17T06:15:00Z")).toBe("17 Oct 2026, 11:45 IST");
    // 20:00 UTC is already the next day in India
    expect(formatDate("2026-10-17T20:00:00Z")).toBe("18 Oct 2026");
    expect(formatDateTime(null)).toBe("");
  });
});

describe("password length", () => {
  it("counts characters as people do, like the server", () => {
    expect(characterCount("abc")).toBe(3);
    expect(characterCount(String.fromCodePoint(0x1f600).repeat(12))).toBe(12);
  });
});

describe("password rules while typing (the server's PasswordPolicy, checked again there)", () => {
  const ok = (next: string, email = "a.reviewer@example.in", current = "old password 1") =>
    passwordChecks(next, email, current).map((check) => check.ok);

  it("accepts a long phrase", () => {
    expect(ok("a long phrase of words")).toEqual([true, true, true, true]);
  });

  it("counts characters for the length and UTF-8 bytes for BCrypt's 72-byte limit", () => {
    expect(ok("short")[0]).toBe(false);
    expect(ok("x".repeat(65))[0]).toBe(false);
    // 30 Devanagari letters: 30 characters (length fine) but 90 bytes in UTF-8
    expect(ok(String.fromCodePoint(0x0915).repeat(30))).toEqual([true, false, true, true]);
  });

  it("refuses the email in any case and the current password", () => {
    expect(ok(" A.Reviewer@Example.IN ")[2]).toBe(false);
    expect(ok("old password 1")[3]).toBe(false);
  });
});
