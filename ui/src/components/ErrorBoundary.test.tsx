import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { createQueryClient, Providers } from "../app/App";

function Broken(): never {
  throw new Error("java.lang.IllegalStateException at Foo.java:42");
}

describe("the error page", () => {
  it("replaces a page that crashes with a message (inside the app's providers, so it can draw itself)", () => {
    vi.spyOn(console, "error").mockImplementation(() => {});
    render(
      <Providers queryClient={createQueryClient()} env="test">
        <Broken />
      </Providers>,
    );
    expect(screen.getByRole("alert")).toHaveTextContent("This page could not be shown");
    expect(screen.getByRole("button", { name: "Reload" })).toBeInTheDocument();
    expect(document.body).not.toHaveTextContent("IllegalStateException");
  });
});
