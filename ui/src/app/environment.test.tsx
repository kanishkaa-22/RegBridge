import { screen, within } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import environment from "../test/fixtures/environment.json";
import { backend, resetBackend, REVIEWER, server } from "../test/server";
import { renderApp } from "../test/render";
import { ENVIRONMENT_TEXT } from "../help/pageGuides";

/** The real environment as its instance would answer: the captured synthetic answer with the real values. */
const REAL = { ...environment, dataKind: "real", synthetic: false, otherEnvironmentUrl: "http://synthetic.localhost:8080" };

describe("the environment badge (from the database, GET /api/environment)", () => {
  beforeEach(() => resetBackend());

  it("marks the login page SYNTHETIC, with no switch link when no other environment is configured", async () => {
    renderApp("/login");
    const badge = await screen.findByTestId("environment-badge");
    expect(badge).toHaveTextContent("SYNTHETIC");
    expect(badge).toHaveAttribute("title", ENVIRONMENT_TEXT.synthetic);
    expect(screen.queryByRole("link", { name: /switch to/i })).not.toBeInTheDocument();
  });

  it("marks every page REAL on the real instance, links to the synthetic one, and says when there is a single operator", async () => {
    server.use(http.get("/api/environment", () =>
      HttpResponse.json(backend.user ? { ...REAL, singleOperator: true } : { ...REAL, singleOperator: null })));
    backend.user = REVIEWER;
    renderApp("/");
    const header = await screen.findByRole("banner");
    expect(await within(header).findByText("REAL")).toBeInTheDocument();
    expect(within(header).getByRole("link", { name: "Switch to the synthetic environment" }))
      .toHaveAttribute("href", "http://synthetic.localhost:8080");
    expect(await screen.findByTestId("single-operator")).toHaveTextContent(ENVIRONMENT_TEXT.singleOperator);
  });

  it("shows no single-operator banner where two people can review (the seed: Reviewers A and B)", async () => {
    backend.user = REVIEWER;
    renderApp("/");
    expect(await within(await screen.findByRole("banner")).findByText("SYNTHETIC")).toBeInTheDocument();
    expect(screen.queryByTestId("single-operator")).not.toBeInTheDocument();
  });
});
