import { MantineProvider } from "@mantine/core";
import { Notifications } from "@mantine/notifications";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { BrowserRouter, Navigate, Route, Routes } from "react-router";
import { AuthProvider } from "../auth/AuthProvider";
import { RequireAuth } from "../auth/RequireAuth";
import { ErrorBoundary } from "../components/ErrorBoundary";
import { ChangePasswordPage } from "../pages/ChangePasswordPage";
import { AdminPage } from "../pages/AdminPage";
import { AiEvidencePage } from "../pages/AiEvidencePage";
import { AiRunDetailPage } from "../pages/AiRunDetailPage";
import { AiRunsPage } from "../pages/AiRunsPage";
import { CoveragePage } from "../pages/CoveragePage";
import { DashboardPage } from "../pages/DashboardPage";
import { ImpactsPage } from "../pages/ImpactsPage";
import { ImportDetailPage } from "../pages/ImportDetailPage";
import { ImportsPage } from "../pages/ImportsPage";
import { LoginPage } from "../pages/LoginPage";
import { NewImportPage } from "../pages/NewImportPage";
import { MappingDetailPage } from "../pages/MappingDetailPage";
import { QueuePage } from "../pages/QueuePage";
import { RequirementDetailPage } from "../pages/RequirementDetailPage";
import { RequirementsPage } from "../pages/RequirementsPage";
import { Layout } from "./Layout";
import { theme } from "./theme";
import type { GuideId } from "../help/pageGuides";

export function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      // a 4xx answer is final (the Problem Detail says why); only network failures are worth one retry
      queries: { retry: (count, error) => error instanceof TypeError && count < 1, refetchOnWindowFocus: false },
      mutations: { retry: false },
    },
  });
}

/** The app's pages (inside the frame) with their "How to read this page" guide; guides.test.tsx checks each. */
export const PAGE_ROUTES: { path: string; guide: GuideId; element: React.ReactNode }[] = [
  { path: "/", guide: "dashboard", element: <DashboardPage /> },
  { path: "/queue", guide: "queue", element: <QueuePage /> },
  { path: "/mappings/:id", guide: "mappingDetail", element: <MappingDetailPage /> },
  { path: "/requirements", guide: "requirements", element: <RequirementsPage /> },
  { path: "/requirements/:id", guide: "requirementDetail", element: <RequirementDetailPage /> },
  { path: "/coverage", guide: "coverage", element: <CoveragePage /> },
  { path: "/imports", guide: "imports", element: <ImportsPage /> },
  { path: "/imports/new", guide: "newImport", element: <NewImportPage /> },
  { path: "/imports/:id", guide: "importDetail", element: <ImportDetailPage /> },
  { path: "/impacts", guide: "impacts", element: <ImpactsPage /> },
  { path: "/ai-runs", guide: "aiRuns", element: <AiRunsPage /> },
  { path: "/ai-runs/:id", guide: "aiRunDetail", element: <AiRunDetailPage /> },
  { path: "/ai-evidence", guide: "aiEvidence", element: <AiEvidencePage /> },
  { path: "/admin", guide: "admin", element: <AdminPage /> },
];

/** Routes; everything except the login page needs a logged-in user (RequireAuth). */
export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<RequireAuth />}>
        <Route path="/change-password" element={<ChangePasswordPage />} />
        <Route element={<Layout />}>
          {PAGE_ROUTES.map((page) => (
            <Route key={page.path} path={page.path} element={page.element} />
          ))}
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
export function Providers({ children, queryClient, env = "default" }: {
  children: React.ReactNode;
  queryClient: QueryClient;
  /** "test": Mantine without transitions (component tests) */
  env?: "default" | "test";
}) {
  return (
    <MantineProvider theme={theme} withCssVariables={false} withGlobalClasses={false} forceColorScheme="light" env={env}>
      <Notifications position="top-right" />
      {/* inside MantineProvider: the error page uses Mantine components itself */}
      <ErrorBoundary>
        <QueryClientProvider client={queryClient}>
          <AuthProvider>{children}</AuthProvider>
        </QueryClientProvider>
      </ErrorBoundary>
    </MantineProvider>
  );
}

const queryClient = createQueryClient();

export function App() {
  return (
    <Providers queryClient={queryClient}>
      <BrowserRouter>
        <AppRoutes />
      </BrowserRouter>
    </Providers>
  );
}
