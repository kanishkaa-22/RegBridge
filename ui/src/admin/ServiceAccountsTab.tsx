import { useState } from "react";
import { Badge, Box, Button, Card, Group, Loader, NumberInput, Stack, Table, Text, TextInput, Title, Tooltip } from "@mantine/core";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { $api, fetchClient } from "../api/client";
import type { components } from "../api/schema";
import { formatDate } from "../app/format";
import { ProblemAlert } from "../components/ProblemAlert";
import { HelpHeader, Term } from "../help/PageGuide";
import { ConfirmDialog, invalidateAdmin, must, SecretDialog, type Secret } from "./dialogs";
import type { UserItem } from "./UsersTab";

export type ApiKey = components["schemas"]["ApiKeyItem"];

/** At most this many working (active) keys per service account: enough to rotate. */
export const MAX_ACTIVE_KEYS = 2;
const STATUS_COLOR: Record<string, string> = { active: "green", expired: "gray", revoked: "red" };

/** Every key, page by page (100 per request, the API's maximum). */
async function allKeys(): Promise<ApiKey[]> {
  const keys: ApiKey[] = [];
  for (let page = 0; ; page++) {
    const data = await must(fetchClient.GET("/api/admin/api-keys", {
      params: { query: { page, size: 100, sort: ["createdAt,desc"] } },
    }));
    keys.push(...data.items);
    if (!data.hasNext) {
      return keys;
    }
  }
}

/** Why no new key can be created for this account now, or null. */
export function keyBlocked(account: UserItem, keys: readonly ApiKey[]): string | null {
  if (!account.active) {
    return "The account is inactive: reactivate it on the Users tab first.";
  }
  const working = keys.filter((key) => key.status === "active").length;
  return working >= MAX_ACTIVE_KEYS
    ? `Already ${working} working keys (the most allowed): revoke the old one once the service uses the new one.`
    : null;
}

function KeysTable({ keys, onRevoke }: { keys: ApiKey[]; onRevoke: (key: ApiKey) => void }) {
  if (keys.length === 0) {
    return <Text size="sm" c="dimmed">No API keys yet.</Text>;
  }
  return (
    <Box style={{ overflowX: "auto" }}>
      <Table fz="sm" verticalSpacing={4} aria-label="API keys">
        <Table.Thead>
          <Table.Tr>
            <Table.Th><HelpHeader page="admin" term="Key ID" /></Table.Th>
            <Table.Th><HelpHeader page="admin" term="Label" /></Table.Th>
            <Table.Th><HelpHeader page="admin" term="Key status" /></Table.Th>
            <Table.Th><HelpHeader page="admin" term="Issued" /></Table.Th>
            <Table.Th><HelpHeader page="admin" term="Expires" /></Table.Th>
            <Table.Th><HelpHeader page="admin" term="Revoked" /></Table.Th>
            <Table.Th><HelpHeader page="admin" term="Key actions" /></Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {keys.map((key) => (
            <Table.Tr key={key.id}>
              <Table.Td><Text size="sm" ff="monospace">{key.keyId}</Text></Table.Td>
              <Table.Td>{key.label}</Table.Td>
              <Table.Td>
                <Term page="admin" term="Key status badge" badge>
                  <Badge size="sm" variant="light" color={STATUS_COLOR[key.status ?? ""] ?? "gray"}>{key.status}</Badge>
                </Term>
              </Table.Td>
              <Table.Td><Text size="xs">{formatDate(key.createdAt)}{key.createdByName && `, ${key.createdByName}`}</Text></Table.Td>
              <Table.Td><Text size="xs">{key.expiresAt ? formatDate(key.expiresAt) : "no expiry"}</Text></Table.Td>
              <Table.Td>
                <Text size="xs">{key.revokedAt ? `${formatDate(key.revokedAt)}, ${key.revokedByName ?? "?"}` : "-"}</Text>
              </Table.Td>
              <Table.Td>
                {key.status !== "revoked" && (
                  <Button size="compact-xs" variant="light" color="red" onClick={() => onRevoke(key)}>Revoke</Button>
                )}
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Box>
  );
}

/**
 * Service accounts (the AI service and the like): each with its API keys. A key is shown once at creation (only its
 * SHA-256 is stored); rotation = a new key, switch the service to it, revoke the old one.
 */
export function ServiceAccountsTab() {
  const queryClient = useQueryClient();
  const accounts = $api.useQuery("get", "/api/admin/users", {
    params: { query: { role: "service", page: 0, size: 100, sort: ["email,asc"] } },
  });
  const keys = useQuery({ queryKey: ["get", "/api/admin/api-keys", "all"], queryFn: allKeys });
  const [creatingAccount, setCreatingAccount] = useState(false);
  const [keyFor, setKeyFor] = useState<UserItem | null>(null);
  const [revoking, setRevoking] = useState<ApiKey | null>(null);
  const [secret, setSecret] = useState<Secret | null>(null);
  const refresh = () => invalidateAdmin(queryClient);

  return (
    <Stack>
      <Group justify="space-between">
        <Text size="sm" c="dimmed" maw={760}>
          A service account is a program, not a person: it has no password and authenticates with an API key on every
          request (header X-API-Key). Keys expire (at most 365 days, default 180); at most {MAX_ACTIVE_KEYS} work at
          the same time, so you can rotate without a gap.
        </Text>
        <Button onClick={() => setCreatingAccount(true)}>Create service account</Button>
      </Group>
      <ProblemAlert error={accounts.error ?? keys.error} />
      {(accounts.isPending || keys.isPending) && <Loader aria-label="Loading" />}
      {accounts.data && accounts.data.items.length === 0 && <Text c="dimmed">No service accounts yet.</Text>}
      {accounts.data && keys.data && accounts.data.items.map((account) => {
        const own = keys.data.filter((key) => key.serviceAccountId === account.id);
        const reason = keyBlocked(account, own);
        const create = (
          <Button size="xs" disabled={reason !== null} onClick={() => setKeyFor(account)}>Create API key</Button>
        );
        return (
          <Card key={account.id} withBorder>
            <Group justify="space-between" mb="xs">
              <div>
                <Group gap="xs">
                  <Title order={5}>{account.displayName}</Title>
                  <Term page="admin" term="Active badge" badge>
                    <Badge size="sm" variant="light" color={account.active ? "green" : "gray"}>
                      {account.active ? "active" : "inactive"}
                    </Badge>
                  </Term>
                </Group>
                <Text size="xs" c="dimmed">{account.email}</Text>
              </div>
              {reason ? <Tooltip label={reason} multiline w={280}><span>{create}</span></Tooltip> : create}
            </Group>
            <KeysTable keys={own} onRevoke={setRevoking} />
          </Card>
        );
      })}

      <CreateServiceAccountDialog opened={creatingAccount} onClose={() => setCreatingAccount(false)} onDone={refresh} />
      <CreateKeyDialog account={keyFor} onClose={() => setKeyFor(null)} onCreated={(created, account) => {
        void refresh();
        setSecret({
          title: "API key created",
          label: `API key "${created.key?.label ?? ""}" for ${account.displayName}, valid until ${formatDate(created.key?.expiresAt)}:`,
          value: created.apiKey ?? "",
          next: "Put it into the service's environment (for the AI service: REGBRIDGE_AI_API_KEY, or its git-ignored "
            + ".env), restart the service, then revoke the key it replaces.",
        });
      }} />
      <ConfirmDialog opened={revoking !== null} title="Revoke API key" confirmLabel="Revoke" color="red"
        onClose={() => setRevoking(null)} onConfirm={async () => {
          await must(fetchClient.POST("/api/admin/api-keys/{id}/revoke", { params: { path: { id: revoking!.id } } }));
          await refresh();
        }}>
        <Text size="sm">
          Revoke key <b>{revoking?.keyId}</b> ({revoking?.label}) of {revoking?.serviceAccountName}?
        </Text>
        <Text size="sm">
          It stops working at once and for good (a revoked key can't be restored). A service still using it gets 401
          from then on, so switch it to a newer key first.
        </Text>
      </ConfirmDialog>
      <SecretDialog secret={secret} onClose={() => setSecret(null)} />
    </Stack>
  );
}

function CreateServiceAccountDialog({ opened, onClose, onDone }: {
  opened: boolean;
  onClose: () => void;
  onDone: () => Promise<unknown>;
}) {
  const [email, setEmail] = useState("");
  const [displayName, setDisplayName] = useState("");
  const close = () => {
    setEmail("");
    setDisplayName("");
    onClose();
  };
  return (
    <ConfirmDialog opened={opened} title="Create service account" confirmLabel="Create service account"
      disabled={email.trim() === "" || displayName.trim() === ""} onClose={close}
      onConfirm={async () => {
        await must(fetchClient.POST("/api/admin/service-accounts", {
          body: { email: email.trim(), displayName: displayName.trim() },
        }));
        await onDone();
      }}>
      <TextInput label="Email" description="An identifier only: a service account never logs in with it" required
        value={email} onChange={(event) => setEmail(event.currentTarget.value)} />
      <TextInput label="Display name" description="Shown on the AI's suggestion runs and in histories" required
        value={displayName} onChange={(event) => setDisplayName(event.currentTarget.value)} />
      <Text size="sm">
        The account gets the role service: it can only submit AI suggestions and read what it matches against, never
        review. It has no key yet; create one next.
      </Text>
    </ConfirmDialog>
  );
}

function CreateKeyDialog({ account, onClose, onCreated }: {
  account: UserItem | null;
  onClose: () => void;
  onCreated: (created: components["schemas"]["Created"], account: UserItem) => void;
}) {
  const [label, setLabel] = useState("");
  const [days, setDays] = useState<number>(180);
  const close = () => {
    setLabel("");
    setDays(180);
    onClose();
  };
  const daysOk = Number.isInteger(days) && days >= 1 && days <= 365;
  return (
    <ConfirmDialog opened={account !== null} title="Create API key" confirmLabel="Create API key"
      disabled={label.trim() === "" || !daysOk} onClose={close}
      onConfirm={async () => {
        const created = await must(fetchClient.POST("/api/admin/service-accounts/{id}/api-keys", {
          params: { path: { id: account!.id } },
          body: { label: label.trim(), validDays: days },
        }));
        onCreated(created, account!);
      }}>
      <Text size="sm">New key for <b>{account?.displayName}</b> ({account?.email}).</Text>
      <TextInput label="Label" description="What the key is for, e.g. ai-service laptop 2026-10" required
        value={label} onChange={(event) => setLabel(event.currentTarget.value)} />
      <NumberInput label="Valid for (days)" description="1 to 365; rotate before it expires" min={1} max={365}
        value={days} onChange={(value) => setDays(typeof value === "number" ? value : Number(value))}
        error={daysOk ? null : "1 to 365 days"} />
      <Text size="sm">The full key is shown once, after this. RegBridge keeps only its SHA-256.</Text>
    </ConfirmDialog>
  );
}
