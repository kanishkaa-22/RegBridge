import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import spec from "../../openapi.json";
import { check, type Spec } from "./schemaCheck";
import { createdKey, createdUser } from "./admin";
import { uploaded } from "./imports";
import { ADMIN, REVIEWER } from "./server";

/**
 * The fixtures are real responses from regbridge_dev (scripts/capture-fixtures.mjs). Each must match its schema in
 * openapi.json: if the API changes, this fails until they are captured again; and if the spec describes something
 * differently from what the server really sends, this fails too.
 */
const FIXTURES: Record<string, string> = {
  "mappings-pending": "PageResponseMappingQueueItem",
  "mappings-approved": "PageResponseMappingQueueItem",
  "mapping-conflict": "MappingQueueItem",
  "mapping-conflict-history": "MappingHistory",
  "mapping-approved-history": "MappingHistory",
  "artifact-conflict": "ArtifactDetail",
  "coverage-summary": "CoverageSummary",
  "coverage-cells": "PageResponseCoverageCell",
  "impacts-summary": "ImpactSummary",
  impacts: "PageResponseImpactItem",
  "suggestion-runs": "PageResponseSuggestionRunSummary",
  "suggestion-run-detail": "SuggestionRunDetail",
  products: "PageResponseProductListItem",
  requirements: "PageResponseRequirementListItem",
  "requirement-reworded": "RequirementDetail",
  regulations: "PageResponseRegulationListItem",
  applicability: "PageResponseApplicabilityItem",
  "applicability-history": "ApplicabilityHistory",
  imports: "PageResponseImportBatchListItem",
  "import-pending": "ImportBatchDetail",
  "import-confirmed": "ImportBatchDetail",
  "import-history": "ImportHistory",
  "ai-metrics": "AiMetrics",
  environment: "AppEnvironment",
  "admin-users": "PageResponseUserAdminItem",
  "admin-service-accounts": "PageResponseUserAdminItem",
  "admin-api-keys": "PageResponseApiKeyItem",
  "admin-user-history": "UserHistory",
};

const read = (name: string) => JSON.parse(readFileSync(join(__dirname, "fixtures", name + ".json"), "utf-8"));

describe("captured fixtures match the API description", () => {
  for (const [fixture, schema] of Object.entries(FIXTURES)) {
    it(`${fixture} is a ${schema}`, () => {
      expect(check(read(fixture), { $ref: `#/components/schemas/${schema}` }, spec as unknown as Spec)).toEqual([]);
    });
  }
});

describe("hand-written test data matches too", () => {
  it("the test users are Me", () => {
    expect(check(REVIEWER as never, { $ref: "#/components/schemas/Me" }, spec as unknown as Spec)).toEqual([]);
    expect(check(ADMIN as never, { $ref: "#/components/schemas/Me" }, spec as unknown as Spec)).toEqual([]);
  });

  it("the answers that carry a secret (never captured: they are writes) match theirs", () => {
    expect(check(createdUser as never, { $ref: "#/components/schemas/UserWithTemporaryPassword" },
      spec as unknown as Spec)).toEqual([]);
    expect(check(createdKey as never, { $ref: "#/components/schemas/Created" }, spec as unknown as Spec)).toEqual([]);
    expect(check(uploaded as never, { $ref: "#/components/schemas/DocumentItem" }, spec as unknown as Spec)).toEqual([]);
  });
});

describe("the checker", () => {
  const tiny: Spec = {
    components: {
      schemas: {
        Item: {
          type: "object",
          properties: { id: { type: "string" }, status: { type: "string", enum: ["a", "b"] },
            note: { type: ["string", "null"] }, tags: { type: "array", items: { type: "string" } },
            ref: { anyOf: [{ $ref: "#/components/schemas/Ref" }, { type: "null" }] } },
          required: ["id", "status"],
        },
        Ref: { type: "object", properties: { n: { type: "number" } }, required: ["n"] },
      },
    },
  };
  const item = { $ref: "#/components/schemas/Item" };

  it("accepts a matching value", () => {
    expect(check({ id: "x", status: "a", note: null, tags: ["t"], ref: { n: 1 } }, item, tiny)).toEqual([]);
  });

  it("reports wrong types, missing and undeclared fields, enums, array elements and refs", () => {
    expect(check({ id: 1, status: "c", tags: [2], ref: { n: "1" }, extra: true }, item, tiny)).toEqual([
      "$.id: expected string, got integer",
      "$.status: \"c\" is not one of [\"a\",\"b\"]",
      "$.tags[0]: expected string, got integer",
      "$.ref.n: expected number, got string",
      "$.ref: expected null, got object",
      "$.extra: not in the schema",
    ]);
    expect(check({ id: "x" }, item, tiny)).toEqual(["$.status: required but missing"]);
  });
});
