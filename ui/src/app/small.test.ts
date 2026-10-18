import { describe, expect, it } from "vitest";
import { can } from "../auth/permissions";
import { characterCount } from "../pages/ChangePasswordPage";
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
