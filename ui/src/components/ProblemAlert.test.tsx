import { MantineProvider } from "@mantine/core";
import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { isProblem } from "../api/problem";
import { ProblemAlert } from "./ProblemAlert";

const show = (error: unknown) =>
  render(
    <MantineProvider>
      <ProblemAlert error={error} />
    </MantineProvider>,
  );

describe("ProblemAlert", () => {
  it("shows the title and the detail of a Problem Detail", () => {
    show({
      type: "urn:regbridge:problem:mapping-already-decided",
      title: "Mapping already decided",
      status: 409,
      detail: "Synthetic Reviewer B rejected it at 10:15.",
    });
    expect(screen.getByRole("alert")).toHaveTextContent("Mapping already decided");
    expect(screen.getByRole("alert")).toHaveTextContent("Synthetic Reviewer B rejected it at 10:15.");
  });

  it("adds hints for some types", () => {
    show({ type: "urn:regbridge:problem:access-denied", title: "Access denied", status: 403, detail: "No." });
    expect(screen.getByRole("alert")).toHaveTextContent("Your role does not allow this.");
  });

  it("explains a network failure without technical details", () => {
    show(new TypeError("Failed to fetch"));
    expect(screen.getByRole("alert")).toHaveTextContent("The server could not be reached.");
    expect(screen.getByRole("alert")).not.toHaveTextContent("Failed to fetch");
  });

  it("never shows the text of an unexpected error (it may hold a stack trace)", () => {
    show(new Error("java.lang.NullPointerException at com.regbridge.core.Foo.bar(Foo.java:42)"));
    expect(screen.getByRole("alert")).toHaveTextContent("The request failed unexpectedly.");
    expect(screen.getByRole("alert")).not.toHaveTextContent("NullPointerException");
  });

  it("shows nothing without an error", () => {
    show(null);
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("recognises only RegBridge Problem Details", () => {
    expect(isProblem({ type: "urn:regbridge:problem:x", title: "X", status: 400 })).toBe(true);
    expect(isProblem({ type: "about:blank", title: "X", status: 400 })).toBe(false);
    expect(isProblem({ type: "urn:regbridge:problem:x" })).toBe(false);
    expect(isProblem("urn:regbridge:problem:x")).toBe(false);
    expect(isProblem(null)).toBe(false);
  });
});
