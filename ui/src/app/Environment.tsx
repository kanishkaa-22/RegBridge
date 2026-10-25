import { Alert, Anchor, Badge } from "@mantine/core";
import { IconArrowsExchange } from "@tabler/icons-react";
import { $api } from "../api/client";
import type { components } from "../api/schema";
import { ENVIRONMENT_TEXT } from "../help/pageGuides";

export type AppEnvironment = components["schemas"]["AppEnvironment"];

/**
 * Which environment this instance is, from its database (GET /api/environment; anyone may ask, so the login page
 * shows it too). Asked again on every mount: whether there is a single operator is told only to logged-in people.
 */
export function useEnvironment() {
  return $api.useQuery("get", "/api/environment", {}, { staleTime: 0 });
}

/** SYNTHETIC (orange, as the synthetic markers elsewhere) or REAL (dark indigo, a colour used for nothing else). */
export function EnvironmentBadge({ environment }: { environment: AppEnvironment | undefined }) {
  if (!environment?.dataKind) {
    return null;
  }
  const real = environment.dataKind === "real";
  return (
    <Badge
      color={real ? "indigo.9" : "orange"}
      variant={real ? "filled" : "light"}
      title={real ? ENVIRONMENT_TEXT.real : ENVIRONMENT_TEXT.synthetic}
      data-testid="environment-badge"
    >
      {real ? "REAL" : "SYNTHETIC"}
    </Badge>
  );
}

/** "Switch environment": the other instance's address, when one is configured. */
export function SwitchEnvironmentLink({ environment }: { environment: AppEnvironment | undefined }) {
  if (!environment?.otherEnvironmentUrl) {
    return null;
  }
  const other = environment.dataKind === "real" ? "synthetic" : "real";
  return (
    <Anchor href={environment.otherEnvironmentUrl} size="sm" title={ENVIRONMENT_TEXT.switchLink}>
      <IconArrowsExchange size={14} style={{ verticalAlign: "middle", marginRight: 4 }} />
      Switch to the {other} environment
    </Anchor>
  );
}

/** Shown on every page while fewer than two active people can review. */
export function SingleOperatorBanner({ environment }: { environment: AppEnvironment | undefined }) {
  if (!environment?.singleOperator) {
    return null;
  }
  return (
    <Alert color="indigo" radius={0} py={6} role="status" data-testid="single-operator">
      {ENVIRONMENT_TEXT.singleOperator}
    </Alert>
  );
}
