import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { $api, csrfHeaders, ensureCsrf, onSessionEnded } from "../api/client";
import type { components } from "../api/schema";

export type Me = components["schemas"]["Me"];

/** Why the user is on the login page, shown there. */
export type LoginNotice = { kind: "session-ended"; detail: string | null } | { kind: "password-changed" } | null;

interface AuthState {
  /** undefined while loading, null when nobody is logged in */
  user: Me | null | undefined;
  notice: LoginNotice;
  /** after a successful login: read who we are again */
  refresh: () => Promise<void>;
  logout: () => Promise<void>;
  /** the server ended the session (own password change): forget everything, show why on the login page */
  sessionGone: (notice: LoginNotice) => void;
  clearNotice: () => void;
}

const AuthContext = createContext<AuthState | null>(null);

const ME_PATH = "/api/auth/me";

/**
 * Who is logged in: GET /api/auth/me on load (401 = nobody). Makes sure the CSRF cookie exists first. When any
 * other request comes back 401 the session ended (timeout, or an admin changed the account): all cached data is
 * dropped and the login page says why.
 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [csrfReady, setCsrfReady] = useState(false);
  const [notice, setNotice] = useState<LoginNotice>(null);

  useEffect(() => {
    ensureCsrf().finally(() => setCsrfReady(true));
  }, []);

  const me = $api.useQuery("get", "/api/auth/me", {}, { retry: false, enabled: csrfReady, staleTime: Infinity });

  /**
   * Nobody is logged in any more: "who am I" becomes null in place (the page watches that query, so it must not be
   * removed) and every other cached answer is dropped, so nothing of the previous user stays on screen.
   */
  const forgetUser = useCallback(() => {
    queryClient.removeQueries({ predicate: (query) => query.queryKey[1] !== ME_PATH });
    queryClient.setQueryData(["get", ME_PATH, {}], null);
  }, [queryClient]);

  const sessionGone = useCallback(
    (next: LoginNotice) => {
      forgetUser();
      setNotice(next);
    },
    [forgetUser],
  );

  useEffect(() => onSessionEnded((detail) => sessionGone({ kind: "session-ended", detail })), [sessionGone]);

  const refresh = useCallback(async () => {
    await me.refetch();
  }, [me]);

  const logout = useCallback(async () => {
    await fetch("/api/auth/logout", { method: "POST", credentials: "same-origin", headers: csrfHeaders() });
    forgetUser();
    setNotice(null);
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
