import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { focusManager } from "@tanstack/react-query";
import { http, HttpResponse } from "msw";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { fetchClient } from "../api/client";
import { renderApp } from "../test/render";
import { backend, problem, resetBackend, REVIEWER, server } from "../test/server";
import { CHANNEL_NAME, closeChannelForTests, isSessionMessage, type SessionMessage } from "./sessionSync";

/** "Another tab": its own channel on the same name, recording what this tab announces. */
let otherTab: BroadcastChannel;
let heard: SessionMessage[];

beforeEach(() => {
  resetBackend();
  heard = [];
  otherTab = new BroadcastChannel(CHANNEL_NAME);
  otherTab.onmessage = (event) => heard.push(event.data);
});

afterEach(() => {
  otherTab.close();
  closeChannelForTests();
  act(() => focusManager.setFocused(undefined));
});

const fromOtherTab = (message: SessionMessage) => act(() => otherTab.postMessage(message));

describe("messages between tabs", () => {
  it("accepts only the four session messages", () => {
    expect(isSessionMessage({ type: "logged-in" })).toBe(true);
    expect(isSessionMessage({ type: "session-ended", detail: null })).toBe(true);
    expect(isSessionMessage({ type: "session-ended", detail: "Ended." })).toBe(true);
    expect(isSessionMessage({ type: "session-ended", detail: 42 })).toBe(false);
    expect(isSessionMessage({ type: "delete-everything" })).toBe(false);
    expect(isSessionMessage("logged-out")).toBe(false);
    expect(isSessionMessage(null)).toBe(false);
  });
});

describe("following the other tabs", () => {
  it("shows the login page when another tab logged out", async () => {
    backend.user = REVIEWER;
    renderApp("/");
    await screen.findByRole("heading", { name: /Welcome/ });
    backend.user = null;
    await fromOtherTab({ type: "logged-out" });
    expect(await screen.findByText("You logged out in another tab of this browser.")).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: /Welcome/ })).not.toBeInTheDocument();
  });

  it("shows the login page with the server's reason when another tab found the session ended", async () => {
    backend.user = REVIEWER;
    renderApp("/");
    await screen.findByRole("heading", { name: /Welcome/ });
    await fromOtherTab({ type: "session-ended", detail: "Your session was ended because your role changed." });
    expect(await screen.findByText("Your session was ended because your role changed.")).toBeInTheDocument();
  });

  it("follows a password change in another tab", async () => {
    backend.user = REVIEWER;
    renderApp("/");
    await screen.findByRole("heading", { name: /Welcome/ });
    await fromOtherTab({ type: "password-changed" });
    expect(await screen.findByText("Log in with your new password.")).toBeInTheDocument();
  });

  it("leaves the login page when another tab logged in", async () => {
    renderApp("/");
    await screen.findByRole("button", { name: "Log in" });
    backend.user = REVIEWER;
    await fromOtherTab({ type: "logged-in" });
    expect(await screen.findByRole("heading", { name: "Welcome, Synthetic Reviewer A" })).toBeInTheDocument();
  });

  it("does not answer what it hears (no echo between tabs)", async () => {
    backend.user = REVIEWER;
    renderApp("/");
    await screen.findByRole("heading", { name: /Welcome/ });
    await fromOtherTab({ type: "logged-out" });
    await screen.findByText("You logged out in another tab of this browser.");
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(heard).toEqual([]);
  });
});

describe("telling the other tabs", () => {
  it("announces a logout", async () => {
    backend.user = REVIEWER;
    renderApp("/");
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: /Synthetic Reviewer A/ }));
    await user.click(await screen.findByRole("menuitem", { name: "Log out" }));
    await waitFor(() => expect(heard).toEqual([{ type: "logged-out" }]));
  });

  it("announces a login", async () => {
    server.use(
      http.post("/api/auth/login", () => {
        backend.user = REVIEWER;
        return HttpResponse.json(REVIEWER);
      }),
    );
    renderApp("/");
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText(/^Email/), "reviewer.a@regbridge.local");
    await user.type(screen.getByLabelText(/^Password/), "RegBridge-Demo-2026");
    await user.click(screen.getByRole("button", { name: "Log in" }));
    await screen.findByRole("heading", { name: /Welcome/ });
    await waitFor(() => expect(heard).toEqual([{ type: "logged-in" }]));
  });

  it("announces a session the server ended (a 401 on any request)", async () => {
    backend.user = REVIEWER;
    server.use(
      http.get("/api/products", () =>
        problem(401, "unauthenticated", "Authentication required", "Your session was ended. Log in again."),
      ),
    );
    renderApp("/");
    await screen.findByRole("heading", { name: /Welcome/ });
    await act(async () => {
      await fetchClient.GET("/api/products", { params: { query: {} } });
    });
    await waitFor(() =>
      expect(heard).toEqual([{ type: "session-ended", detail: "Your session was ended. Log in again." }]),
    );
  });

  it("announces its own password change", async () => {
    backend.user = { ...REVIEWER, mustChangePassword: true };
    server.use(
      http.post("/api/auth/password", () => {
        backend.user = null;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    renderApp("/");
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText(/^Temporary password/), "Temp-abcdefghij23");
    await user.type(screen.getByLabelText(/^New password/), "my own long password");
    await user.type(screen.getByLabelText(/^Repeat the new password/), "my own long password");
    await user.click(screen.getByRole("button", { name: "Change password" }));
    await waitFor(() => expect(heard).toEqual([{ type: "password-changed" }]));
  });
});

describe("a tab that missed everything", () => {
  it("checks the session again when it comes back into view, and tells the other tabs if it ended", async () => {
    backend.user = REVIEWER;
    renderApp("/");
    await screen.findByRole("heading", { name: /Welcome/ });
    backend.user = null; // timed out on the server while the tab was in the background
    act(() => focusManager.setFocused(false));
    act(() => focusManager.setFocused(true));
    expect(await screen.findByText("Log in again to continue.")).toBeInTheDocument();
    await waitFor(() => expect(heard).toEqual([{ type: "session-ended", detail: null }]));
  });
});
