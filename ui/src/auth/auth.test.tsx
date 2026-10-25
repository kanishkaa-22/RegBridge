import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import { fetchClient } from "../api/client";
import { backend, problem, resetBackend, REVIEWER, server } from "../test/server";
import { renderApp } from "../test/render";
import { passwordChecks } from "../pages/ChangePasswordPage";

const EMAIL = "reviewer.a@regbridge.local";

async function logIn(email = EMAIL, password = "RegBridge-Demo-2026") {
  const user = userEvent.setup();
  await user.type(await screen.findByLabelText(/^Email/), email);
  await user.type(screen.getByLabelText(/^Password/), password);
  await user.click(screen.getByRole("button", { name: "Log in" }));
  return user;
}

describe("logging in", () => {
  beforeEach(resetBackend);

  it("shows the login page when nobody is logged in", async () => {
    renderApp("/");
    expect(await screen.findByRole("button", { name: "Log in" })).toBeInTheDocument();
  });

  it("logs in with the CSRF token and shows who is logged in", async () => {
    let seen: { body: unknown; csrf: string | null } | null = null;
    server.use(
      http.post("/api/auth/login", async ({ request }) => {
        seen = { body: await request.json(), csrf: request.headers.get("X-XSRF-TOKEN") };
        backend.user = REVIEWER;
        return HttpResponse.json(REVIEWER);
      }),
    );
    renderApp("/");
    await logIn();
    expect(await screen.findByRole("heading", { name: "Welcome, Synthetic Reviewer A" })).toBeInTheDocument();
    expect(seen).toEqual({ body: { email: EMAIL, password: "RegBridge-Demo-2026" }, csrf: "token-1" });
    expect(await screen.findByText("SYNTHETIC")).toBeInTheDocument();
  });

  it("shows the server's message for a failed login and clears the password", async () => {
    server.use(
      http.post("/api/auth/login", () =>
        problem(401, "login-failed", "Login failed", "Email or password is wrong, or this account cannot log in right now."),
      ),
    );
    renderApp("/");
    await logIn(EMAIL, "wrong password");
    expect(await screen.findByRole("alert")).toHaveTextContent("Email or password is wrong");
    expect(screen.getByLabelText(/^Password/)).toHaveValue("");
  });

  it("waits for Retry-After after too many attempts", async () => {
    server.use(
      http.post("/api/auth/login", () =>
        problem(429, "too-many-login-attempts", "Too many login attempts", "Try again in 42 seconds.", {
          retryAfterSeconds: 42,
        }),
      ),
    );
    renderApp("/");
    await logIn();
    expect(await screen.findByRole("button", { name: "Try again in 42 s" })).toBeDisabled();
    expect(screen.getByRole("alert")).toHaveTextContent("You can try again in 42 seconds.");
  });
});

describe("temporary passwords", () => {
  beforeEach(resetBackend);

  it("sends a user with a temporary password to the change-password page, whatever page they ask for", async () => {
    backend.user = { ...REVIEWER, mustChangePassword: true };
    renderApp("/");
    expect(await screen.findByRole("heading", { name: "Set your own password" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cancel" })).not.toBeInTheDocument();
    // why they are here, and a way out that isn't a dead end
    expect(screen.getByText(/An admin created your account or reset your password/)).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole("button", { name: "Log out" }));
    expect(await screen.findByRole("button", { name: "Log in" })).toBeInTheDocument();
  });

  it("shows the rules while typing: length, bytes, not the email, not the current one", async () => {
    backend.user = REVIEWER;
    renderApp("/change-password");
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText(/^Current password/), "the current one!");
    await user.type(screen.getByLabelText(/^New password/), REVIEWER.email!.toUpperCase());
    const rules = screen.getByRole("list", { name: "Password rules" });
    expect(within(rules).getByText("Not your email").closest("li")).toHaveTextContent("Not your email");
    expect(passwordChecks(REVIEWER.email!.toUpperCase(), REVIEWER.email, "x").map((c) => c.ok))
      .toEqual([true, true, false, true]);
    expect(screen.getByRole("button", { name: "Change password" })).toBeDisabled();
  });

  it("changes the password, then asks for a new login (the server ended the session)", async () => {
    backend.user = { ...REVIEWER, mustChangePassword: true };
    let sent: unknown = null;
    server.use(
      http.post("/api/auth/password", async ({ request }) => {
        sent = await request.json();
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
    expect(await screen.findByText("Password changed: log in again")).toBeInTheDocument();
    expect(sent).toEqual({ currentPassword: "Temp-abcdefghij23", newPassword: "my own long password" });
  });

  it("checks length and repetition before sending, and shows the server's refusal", async () => {
    backend.user = REVIEWER;
    server.use(
      http.post("/api/auth/password", () =>
        problem(403, "current-password-incorrect", "Current password incorrect", "The current password is wrong."),
      ),
    );
    renderApp("/change-password");
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText(/^Current password/), "whatever it was");
    await user.type(screen.getByLabelText(/^New password/), "short");
    await user.type(screen.getByLabelText(/^Repeat the new password/), "short");
    const rules = screen.getByRole("list", { name: "Password rules" });
    expect(within(rules).getByText("12 to 64 characters (now 5)")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Change password" })).toBeDisabled();

    await user.clear(screen.getByLabelText(/^New password/));
    await user.clear(screen.getByLabelText(/^Repeat the new password/));
    await user.type(screen.getByLabelText(/^New password/), "a long new password");
    await user.type(screen.getByLabelText(/^Repeat the new password/), "a long new password");
    await user.click(screen.getByRole("button", { name: "Change password" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("The current password is wrong.");
  });
});

describe("the session", () => {
  beforeEach(resetBackend);

  it("goes back to the login page with the server's reason when a request finds the session ended", async () => {
    backend.user = REVIEWER;
    server.use(
      http.get("/api/products", () =>
        problem(401, "unauthenticated", "Authentication required",
          "Your session was ended because your password, role or account changed. Log in again."),
      ),
    );
    renderApp("/");
    await screen.findByRole("heading", { name: /Welcome/ });
    backend.user = null;
    await act(async () => {
      await fetchClient.GET("/api/products", { params: { query: {} } });
    });
    expect(await screen.findByText(/Your session was ended because your password, role or account changed/))
      .toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Log in" })).toBeInTheDocument();
  });

  it("logs out", async () => {
    backend.user = REVIEWER;
    renderApp("/");
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: /Synthetic Reviewer A/ }));
    await user.click(await screen.findByRole("menuitem", { name: "Log out" }));
    await waitFor(() => expect(screen.getByRole("button", { name: "Log in" })).toBeInTheDocument());
    expect(backend.user).toBeNull();
  });
});
