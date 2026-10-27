import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import {
  aiService, apiKeysPage, createdKey, createdUser, lockedReviewer, NEW_API_KEY, reviewerA, reviewerC, seeder,
  serviceAccountsPage, TEMPORARY_PASSWORD, userHistory, usersPage,
} from "../test/admin";
import { fill } from "../test/fill";
import { renderApp } from "../test/render";
import { ADMIN, backend, problem, resetBackend, REVIEWER, server } from "../test/server";

beforeEach(() => {
  resetBackend();
  backend.user = ADMIN;
});

const row = (email: string) => screen.getByText(email).closest("tr")!;

async function openUsers() {
  renderApp("/admin");
  return screen.findByRole("table", { name: "Users" });
}

describe("who sees the administration", () => {
  it("only admins have it in the menu; anyone else is told it is for admins", async () => {
    backend.user = REVIEWER;
    renderApp("/admin");
    expect(await screen.findByText("Only admins manage users, service accounts and API keys.")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Administration" })).toBeNull();
  });

  it("an admin sees it in the menu", async () => {
    renderApp("/");
    expect(await screen.findByRole("link", { name: "Administration" })).toHaveAttribute("href", "/admin");
  });
});

describe("users", () => {
  it("lists every account with role, state and the actions that apply", async () => {
    const table = await openUsers();
    expect(within(table).getAllByRole("row")).toHaveLength(usersPage.items.length + 1);
    expect(within(row(reviewerC.email!)).getByText("inactive")).toBeInTheDocument();
    expect(within(row(reviewerC.email!)).getByRole("button", { name: "Reactivate" })).toBeEnabled();
    expect(within(row(reviewerA.email!)).getByRole("button", { name: "Deactivate" })).toBeEnabled();
    expect(within(row(reviewerA.email!)).queryByRole("button", { name: "Unlock" })).toBeNull();
    // a service account has no password and a fixed role
    expect(within(row(aiService.email!)).getByRole("button", { name: "Reset password" })).toHaveAttribute("aria-disabled", "true");
    expect(within(row(aiService.email!)).getByRole("button", { name: "Change role" })).toHaveAttribute("aria-disabled", "true");
  });

  it("your own row: deactivate and reset are disabled, with the reason", async () => {
    await openUsers();
    const own = row(seeder.email!);
    expect(within(own).getByText("(you)")).toBeInTheDocument();
    const deactivate = within(own).getByRole("button", { name: "Deactivate" });
    expect(deactivate).toHaveAttribute("aria-disabled", "true");
    expect(within(own).getByRole("button", { name: "Reset password" })).toHaveAttribute("aria-disabled", "true");
    const reason = "You can't deactivate yourself: another admin can, if needed.";
    // for screen readers: the reason is the button's description
    expect(deactivate).toHaveAccessibleDescription(reason);
    // by mouse
    const user = userEvent.setup();
    await user.hover(deactivate);
    expect(await screen.findByRole("tooltip")).toHaveTextContent(reason);
    await user.unhover(deactivate);
    await waitFor(() => expect(screen.queryByRole("tooltip")).toBeNull());
    // by keyboard: the button takes focus although it is not allowed
    act(() => deactivate.focus());
    expect(deactivate).toHaveFocus();
    expect(await screen.findByRole("tooltip")).toHaveTextContent(reason);
    // and a click does nothing
    await user.click(deactivate);
    expect(screen.queryByRole("dialog", { name: "Deactivate user" })).toBeNull();
  });

  it("filters by role and active in the address", async () => {
    const asked: URLSearchParams[] = [];
    server.use(http.get("/api/admin/users", ({ request }) => {
      asked.push(new URL(request.url).searchParams);
      return HttpResponse.json(usersPage);
    }));
    renderApp("/admin?role=reviewer&active=false");
    await screen.findByRole("table", { name: "Users" });
    // the list's request (the guide's example asks for the first user separately, unfiltered)
    await waitFor(() => expect(asked.some((query) => query.get("role") === "reviewer")).toBe(true));
    expect(asked.find((query) => query.get("role") === "reviewer")!.get("active")).toBe("false");
  });

  it("creates a user after confirmation; the temporary password is shown once and forgotten when closed", async () => {
    let sent: unknown = null;
    server.use(http.post("/api/admin/users", async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json(createdUser, { status: 201 });
    }));
    await openUsers();
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "Create user" }));
    const dialog = await screen.findByRole("dialog", { name: "Create user" });
    expect(within(dialog).getByRole("button", { name: "Create user" })).toBeDisabled();
    await fill(user, within(dialog).getByLabelText(/^Email/), " reviewer.d@example.in ");
    await fill(user, within(dialog).getByLabelText(/^Display name/), "Reviewer D");
    await user.click(within(dialog).getByRole("button", { name: "Create user" }));

    const shown = await screen.findByRole("dialog", { name: "User created" });
    expect(sent).toEqual({ email: "reviewer.d@example.in", displayName: "Reviewer D", role: "reviewer" });
    expect(within(shown).getByText(TEMPORARY_PASSWORD)).toBeInTheDocument();
    expect(within(shown).getByText("It won't be shown again")).toBeInTheDocument();
    expect(within(shown).getByRole("button", { name: "Copy" })).toBeInTheDocument();
    await user.click(within(shown).getByRole("button", { name: /I have copied it/ }));
    await waitFor(() => expect(screen.queryByRole("dialog", { name: "User created" })).toBeNull());
    expect(document.body.textContent).not.toContain(TEMPORARY_PASSWORD);
  });

  it("resets a password after confirmation and shows the new temporary one once", async () => {
    server.use(http.post("/api/admin/users/:id/reset-password", () =>
      HttpResponse.json({ ...createdUser, user: reviewerA })));
    await openUsers();
    const user = userEvent.setup();
    await user.click(within(row(reviewerA.email!)).getByRole("button", { name: "Reset password" }));
    const confirm = await screen.findByRole("dialog", { name: "Reset password" });
    expect(confirm).toHaveTextContent("their open sessions end");
    await user.click(within(confirm).getByRole("button", { name: "Reset password" }));
    const shown = await screen.findByRole("dialog", { name: "Password reset" });
    expect(within(shown).getByText(TEMPORARY_PASSWORD)).toBeInTheDocument();
    await user.click(within(shown).getByRole("button", { name: /I have copied it/ }));
    await waitFor(() => expect(document.body.textContent).not.toContain(TEMPORARY_PASSWORD));
  });

  it("explains the last-active-admin refusal in the dialog", async () => {
    server.use(http.post("/api/admin/users/:id/role", () =>
      problem(409, "last-active-admin", "Last active admin", "User x is the last active admin.")));
    await openUsers();
    const user = userEvent.setup();
    await user.click(within(row(seeder.email!)).getByRole("button", { name: "Change role" }));
    const dialog = await screen.findByRole("dialog", { name: "Change role" });
    await user.click(within(dialog).getByRole("combobox", { name: "New role" }));
    await user.click(await screen.findByRole("option", { name: "reviewer" }));
    expect(dialog).toHaveTextContent("This is you: you lose the admin rights at once");
    await user.click(within(dialog).getByRole("button", { name: "Change role" }));
    const alert = await within(dialog).findByRole("alert");
    expect(alert).toHaveTextContent("Last active admin");
    expect(alert).toHaveTextContent("Make another user admin first");
  });

  it("deactivates after confirmation, saying that nothing is deleted", async () => {
    let called = "";
    server.use(http.post("/api/admin/users/:id/deactivate", ({ params }) => {
      called = String(params.id);
      return HttpResponse.json({ ...reviewerA, active: false });
    }));
    await openUsers();
    const user = userEvent.setup();
    await user.click(within(row(reviewerA.email!)).getByRole("button", { name: "Deactivate" }));
    const dialog = await screen.findByRole("dialog", { name: "Deactivate user" });
    expect(dialog).toHaveTextContent("Nothing is deleted");
    expect(called).toBe(""); // nothing happens before the confirmation
    await user.click(within(dialog).getByRole("button", { name: "Deactivate" }));
    await waitFor(() => expect(called).toBe(reviewerA.id));
  });

  it("offers unlock for a locked account", async () => {
    server.use(http.get("/api/admin/users", () =>
      HttpResponse.json({ ...usersPage, items: usersPage.items.map((u) => (u.id === reviewerA.id ? lockedReviewer : u)) })));
    await openUsers();
    expect(within(row(reviewerA.email!)).getByText("locked")).toBeInTheDocument();
    await userEvent.setup().click(within(row(reviewerA.email!)).getByRole("button", { name: "Unlock" }));
    expect(await screen.findByRole("dialog", { name: "Unlock user" })).toHaveTextContent("after 5 wrong passwords");
  });

  it("shows a user's history from the audit log", async () => {
    await openUsers();
    await userEvent.setup().click(within(row(reviewerA.email!)).getByRole("button", { name: "History" }));
    const dialog = await screen.findByRole("dialog", { name: `History of ${reviewerA.displayName}` });
    for (const event of userHistory.events) {
      expect(await within(dialog).findByText(event.summary!)).toBeInTheDocument();
    }
  });
});

describe("service accounts", () => {
  it("lists each account with its keys", async () => {
    renderApp("/admin?tab=service");
    const keys = await screen.findByRole("table", { name: "API keys" });
    expect(screen.getByText(serviceAccountsPage.items[0]!.displayName!)).toBeInTheDocument();
    expect(within(keys).getByText(apiKeysPage.items[0]!.keyId!)).toBeInTheDocument();
    expect(within(keys).getByRole("button", { name: "Revoke" })).toBeInTheDocument();
  });

  it("creates a key after confirmation; shown once and forgotten when closed", async () => {
    let sent: unknown = null;
    server.use(http.post("/api/admin/service-accounts/:id/api-keys", async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json(createdKey, { status: 201 });
    }));
    renderApp("/admin?tab=service");
    await screen.findByRole("table", { name: "API keys" });
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "Create API key" }));
    const dialog = await screen.findByRole("dialog", { name: "Create API key" });
    await fill(user, within(dialog).getByLabelText(/^Label/), "laptop");
    await user.click(within(dialog).getByRole("button", { name: "Create API key" }));
    const shown = await screen.findByRole("dialog", { name: "API key created" });
    expect(sent).toEqual({ label: "laptop", validDays: 180 });
    expect(within(shown).getByText(NEW_API_KEY)).toBeInTheDocument();
    expect(shown).toHaveTextContent("REGBRIDGE_AI_API_KEY");
    await user.click(within(shown).getByRole("button", { name: /I have copied it/ }));
    await waitFor(() => expect(document.body.textContent).not.toContain(NEW_API_KEY));
  });

  it("refuses a third working key before asking the server, with the rotation rule", async () => {
    const second = { ...apiKeysPage.items[0]!, id: "0b4b4b5e-3333-4c4c-8d8d-000000000003", keyId: "second00001" };
    server.use(http.get("/api/admin/api-keys", () =>
      HttpResponse.json({ ...apiKeysPage, items: [...apiKeysPage.items, second], totalItems: apiKeysPage.totalItems + 1 })));
    renderApp("/admin?tab=service");
    await screen.findByRole("table", { name: "API keys" });
    expect(screen.getByRole("button", { name: "Create API key" })).toHaveAttribute("aria-disabled", "true");
  });

  it("revokes a key after confirmation", async () => {
    let revoked = "";
    server.use(http.post("/api/admin/api-keys/:id/revoke", ({ params }) => {
      revoked = String(params.id);
      return HttpResponse.json({ ...apiKeysPage.items[0]!, status: "revoked" });
    }));
    renderApp("/admin?tab=service");
    const user = userEvent.setup();
    await user.click(within(await screen.findByRole("table", { name: "API keys" })).getByRole("button", { name: "Revoke" }));
    const dialog = await screen.findByRole("dialog", { name: "Revoke API key" });
    expect(dialog).toHaveTextContent("for good");
    await user.click(within(dialog).getByRole("button", { name: "Revoke" }));
    await waitFor(() => expect(revoked).toBe(apiKeysPage.items[0]!.id));
  });
});
