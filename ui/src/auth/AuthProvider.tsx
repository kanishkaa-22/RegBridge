import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { $api, csrfHeaders, ensureCsrf, onSessionEnded } from "../api/client";
import type { components } from "../api/schema";
import { announce, onAnnouncement } from "./sessionSync";

export type Me = components["schemas"]["Me"];

/** Why the user is on the login page, shown there. */
export type LoginNotice =
  | { kind: "session-ended"; detail: string | null }
  | { kind: "password-changed" }
  | { kind: "logged-out-elsewhere" }
  | null;

interface AuthState {
  /** undefined while loading, null when nobody is logged in */
  user: Me | null | undefined;
  notice: LoginNotice;
  /** after a successful login: read who we are again (and tell the other tabs) */
  refresh: () => Promise<void>;
  logout: () => Promise<void>;
  /** the server ended the session (own password change): forget everything, show why on the login page */
  sessionGone: (notice: LoginNotice) => void;
  clearNotice: () => void;
}

const AuthContext = createContext<AuthState | null>(null);

const ME_PATH = "/api/auth/me";
const ME_KEY = ["get", ME_PATH, {}];

/**
 * Who is logged in: GET /api/auth/me on load (401 = nobody), again whenever the tab comes back into view (a session
 * may have timed out or been ended by an admin meanwhile). Makes sure the CSRF cookie exists first.
 * <p>
 * The session is the browser's cookie, shared by all tabs, so every tab must follow it: this tab announces its own
 * login, logout, password change and ended session (sessionSync), and follows the other tabs' announcements.
 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [csrfReady, setCsrfReady] = useState(false);
  const [notice, setNotice] = useState<LoginNotice>(null);

  useEffect(() => {
    ensureCsrf().finally(() => setCsrfReady(true));
  }, []);

  const me = $api.useQuery("get", ME_PATH, {}, {
    retry: false,
    enabled: csrfReady,
    staleTime: Infinity,
    // "always": also when not stale; a tab in the background learns about an ended session when it is looked at
    refetchOnWindowFocus: "always",
  });

  /**
   * Nobody is logged in any more: "who am I" becomes null in place (the page watches that query, so it must not be
   * removed) and every other cached answer is dropped, so nothing of the previous user stays on screen.
   */
  const forgetUser = useCallback(() => {
    queryClient.removeQueries({ predicate: (query) => query.queryKey[1] !== ME_PATH });
    queryClient.setQueryData(ME_KEY, null);
  }, [queryClient]);

  /** Somebody (maybe another user) logged in in another tab: drop what we cached and ask who it is. */
  const reloadUser = useCallback(async () => {
    queryClient.removeQueries({ predicate: (query) => query.queryKey[1] !== ME_PATH });
    await queryClient.refetchQueries({ queryKey: ["get", ME_PATH] });
  }, [queryClient]);

  /** This tab found out the session is gone: forget, say why, tell the other tabs. */
  const sessionGone = useCallback(
    (next: LoginNotice) => {
      forgetUser();
      setNotice(next);
      if (next?.kind === "password-changed") {
        announce({ type: "password-changed" });
      } else if (next?.kind === "session-ended") {
        announce({ type: "session-ended", detail: next.detail });
      }
    },
    [forgetUser],
  );

  useEffect(() => onSessionEnded((detail) => sessionGone({ kind: "session-ended", detail })), [sessionGone]);

  // what the other tabs announce (never echoed back: following an announcement announces nothing)
  useEffect(
    () =>
      onAnnouncement((message) => {
        switch (message.type) {
          case "logged-in":
            setNotice(null);
            void reloadUser();
            break;
          case "logged-out":
            forgetUser();
            setNotice({ kind: "logged-out-elsewhere" });
            break;
          case "password-changed":
            forgetUser();
            setNotice({ kind: "password-changed" });
            break;
          case "session-ended":
            forgetUser();
            setNotice({ kind: "session-ended", detail: message.detail });
            break;
        }
      }),
    [forgetUser, reloadUser],
  );

  // a re-check (tab back in view) answered 401 while someone was logged in here: the session ended meanwhile
  const shownUser = useRef<Me | null>(null);
  useEffect(() => {
    if (me.isError && shownUser.current) {
      shownUser.current = null;
      sessionGone({ kind: "session-ended", detail: null });
    } else if (me.data) {
      shownUser.current = me.data;
    } else if (me.data === null) {
      shownUser.current = null;
    }
  }, [me.isError, me.data, sessionGone]);

  const refresh = useCallback(async () => {
    await queryClient.refetchQueries({ queryKey: ["get", ME_PATH] });
    announce({ type: "logged-in" });
  }, [queryClient]);

  const logout = useCallback(async () => {
    await fetch("/api/auth/logout", { method: "POST", credentials: "same-origin", headers: csrfHeaders() });
    forgetUser();
    setNotice(null);
    announce({ type: "logged-out" });
    await ensureCsrf(true);
  }, [forgetUser]);

  const user: Me | null | undefined = !csrfReady || me.isPending ? undefined : me.isError ? null : (me.data ?? null);

  const value = useMemo<AuthState>(
    () => ({ user, notice, refresh, logout, sessionGone, clearNotice: () => setNotice(null) }),
    [user, notice, refresh, logout, sessionGone],
  );
  return <AuthContext value={value}>{children}</AuthContext>;
}

export function useAuth(): AuthState {
  const auth = useContext(AuthContext);
  if (!auth) {
    throw new Error("useAuth outside AuthProvider");
  }
  return auth;
}
