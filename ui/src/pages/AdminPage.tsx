import { Alert, Group, Stack, Tabs, Title } from "@mantine/core";
import { useSearchParams } from "react-router";
import { $api } from "../api/client";
import { ServiceAccountsTab } from "../admin/ServiceAccountsTab";
import { UsersTab } from "../admin/UsersTab";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { GuideButton } from "../help/PageGuide";
import { adminExample } from "../help/pageGuides";

/**
 * Administration (admins only; the server refuses everyone else anyway): users and service accounts with their API
 * keys. The tab is in the address (?tab=service), like the users' filters.
 */
export function AdminPage() {
  const { user } = useAuth();
  const [params, setParams] = useSearchParams();
  const tab = params.get("tab") === "service" ? "service" : "users";
  const admin = can(user?.role, "admin");
  // the first user, for the guide's worked example (the same request as the Users tab's first page when unfiltered)
  const first = $api.useQuery("get", "/api/admin/users", { params: { query: { page: 0, size: 1, sort: ["email,asc"] } } },
    { enabled: admin });

  return (
    <Stack>
      <Group gap="sm" align="center">
        <Title order={2}>Administration</Title>
        <GuideButton id="admin" example={adminExample(first.data?.items[0])} />
      </Group>
      {!admin ? (
        <Alert color="gray">Only admins manage users, service accounts and API keys.</Alert>
      ) : (
        <Tabs value={tab} onChange={(value) => setParams(value === "service" ? { tab: "service" } : {})}>
          <Tabs.List>
            <Tabs.Tab value="users">Users</Tabs.Tab>
            <Tabs.Tab value="service">Service accounts</Tabs.Tab>
          </Tabs.List>
          <Tabs.Panel value="users" pt="md">{tab === "users" && <UsersTab me={user ?? null} />}</Tabs.Panel>
          <Tabs.Panel value="service" pt="md">{tab === "service" && <ServiceAccountsTab />}</Tabs.Panel>
        </Tabs>
      )}
    </Stack>
  );
}
