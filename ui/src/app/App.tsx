import { MantineProvider } from "@mantine/core";
import { Notifications } from "@mantine/notifications";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { BrowserRouter, Navigate, Route, Routes } from "react-router";
import { AuthProvider } from "../auth/AuthProvider";
import { RequireAuth } from "../auth/RequireAuth";
import { ErrorBoundary } from "../components/ErrorBoundary";
import { ChangePasswordPage } from "../pages/ChangePasswordPage";
import { HomePage } from "../pages/HomePage";
import { LoginPage } from "../pages/LoginPage";
import { Layout } from "./Layout";
import { theme } from "./theme";

export function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      // a 4xx answer is final (the Problem Detail says why); only network failures are worth one retry
      queries: { retry: (count, error) => error instanceof TypeError && count < 1, refetchOnWindowFocus: false },
      mutations: { retry: false },
    },
  });
}

/** Routes; everything except the login page needs a logged-in user (RequireAuth). */
export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<RequireAuth />}>
        <Route path="/change-password" element={<ChangePasswordPage />} />
        <Route element={<Layout />}>
          <Route index element={<HomePage />} />
        </Route>
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

/**
 * Mantine without runtime <style> tags (the CSP allows only this origin's files): its CSS variables and global
 * classes come from the imported styles.css (default theme), and the color scheme is fixed to light.
 */
export function Providers({ children, queryClient }: { children: React.ReactNode; queryClient: QueryClient }) {
  return (
    <MantineProvider theme={theme} withCssVariables={false} withGlobalClasses={false} forceColorScheme="light">
      <Notifications position="top-right" />
      <QueryClientProvider client={queryClient}>
        <AuthProvider>{children}</AuthProvider>
      </QueryClientProvider>
    </MantineProvider>
  );
}

const queryClient = createQueryClient();

export function App() {
  return (
    <ErrorBoundary>
      <Providers queryClient={queryClient}>
        <BrowserRouter>
          <AppRoutes />
        </BrowserRouter>
      </Providers>
    </ErrorBoundary>
  );
}
