import { render } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { AppRoutes, createQueryClient, Providers } from "../app/App";

/** The whole app (routes, auth, Mantine) at a path, with a fresh cache. */
export function renderApp(path = "/") {
  return render(
    <Providers queryClient={createQueryClient()} env="test">
      <MemoryRouter initialEntries={[path]}>
        <AppRoutes />
      </MemoryRouter>
    </Providers>,
  );
}
