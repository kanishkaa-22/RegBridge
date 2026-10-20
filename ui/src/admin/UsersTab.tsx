import { useState } from "react";
import {
  Badge, Button, Group, Loader, Modal, Pagination, Select, Stack, Table, Text, TextInput, Tooltip,
} from "@mantine/core";
import { useQueryClient } from "@tanstack/react-query";
import { useSearchParams } from "react-router";
import { $api, fetchClient } from "../api/client";
import type { components } from "../api/schema";
import { formatDate, formatDateTime } from "../app/format";
import type { Me } from "../auth/AuthProvider";
import { ProblemAlert } from "../components/ProblemAlert";
import { HelpHeader, Term } from "../help/PageGuide";
import { HistoryTimeline } from "../mapping/HistoryTimeline";
import { ConfirmDialog, invalidateAdmin, must, SecretDialog, type Secret } from "./dialogs";

export type UserItem = components["schemas"]["UserAdminItem"];
type Role = NonNullable<UserItem["role"]>;
type PersonRole = Exclude<Role, "service">;

export const PAGE_SIZE = 20;
const PERSON_ROLES: PersonRole[] = ["admin", "reviewer", "viewer"];
const ROLE_COLOR: Record<Role, string> = { admin: "grape", reviewer: "blue", viewer: "gray", service: "orange" };
const ROLE_RIGHTS: Record<PersonRole, string> = {
  admin: "everything a reviewer can, plus users, service accounts and API keys",
  reviewer: "read everything and decide: approve or reject mappings, applicability, imports",
  viewer: "read everything, including the audit histories; no decisions",
};

type Action = "role" | "deactivate" | "reactivate" | "reset" | "unlock" | "history";

/** Why an action is not offered on this row, or null when it is. Own row: no deactivate, no reset. */
export function blocked(action: Action, user: UserItem, me: Me | null): string | null {
  const self = me?.id === user.id;
  const service = user.role === "service";
  switch (action) {
    case "deactivate":
      return self ? "You can't deactivate yourself: another admin can, if needed." : null;
    case "reset":
      return self ? "Use Change password in your user menu for your own password."
        : service ? "Service accounts have no password: they use API keys." : null;
    case "role":
      return service ? "A service account always keeps the role service." : null;
    default:
      return null;
  }
}

function RowButton({ label, reason, onClick, color }: {
  label: string;
  reason: string | null;
  onClick: () => void;
  color?: string;
}) {
  const button = (
    <Button size="compact-xs" variant="light" color={color} disabled={reason !== null} onClick={onClick}>
      {label}
    </Button>
  );
  return reason ? <Tooltip label={reason} multiline w={260}><span>{button}</span></Tooltip> : button;
}

/** Name and email, as the dialogs name the user. */
const who = (user: UserItem) => `${user.displayName} (${user.email})`;

function UserStatus({ user }: { user: UserItem }) {
  return (
    <Group gap={4}>
      <Term page="admin" term="Active badge" badge>
        <Badge size="sm" variant="light" color={user.active ? "green" : "gray"}>{user.active ? "active" : "inactive"}</Badge>
      </Term>
      {user.locked && (
        <Term page="admin" term="Locked badge" badge detail={`Locked until ${formatDateTime(user.lockedUntil)}`}>
          <Badge size="sm" variant="light" color="red">locked</Badge>
        </Term>
      )}
      {!user.locked && user.failedLoginCount > 0 && (
        <Term page="admin" term="Wrong passwords badge" badge>
          <Badge size="sm" variant="light" color="orange">{user.failedLoginCount} wrong</Badge>
        </Term>
      )}
      {user.mustChangePassword && (
        <Term page="admin" term="Temporary password badge" badge>
          <Badge size="sm" variant="light" color="yellow">temporary password</Badge>
        </Term>
      )}
    </Group>
  );
}

/**
 * Users: every account (people and service accounts), filtered by role and active in the address. Every change goes
 * through a confirmation that says what it does; new and reset passwords are shown once.
 */
export function UsersTab({ me }: { me: Me | null }) {
  const queryClient = useQueryClient();
  const [params, setParams] = useSearchParams();
  const role = (params.get("role") ?? undefined) as Role | undefined;
  const activeParam = params.get("active");
  const active = activeParam === "true" ? true : activeParam === "false" ? false : undefined;
  const page = Math.max(1, Number(params.get("page") ?? "1") || 1);
  const list = $api.useQuery("get", "/api/admin/users", {
    params: { query: { role, active, page: page - 1, size: PAGE_SIZE, sort: ["email,asc"] } },
  });
  const [acting, setActing] = useState<{ action: Action; user: UserItem } | null>(null);
  const [creating, setCreating] = useState(false);
  const [secret, setSecret] = useState<Secret | null>(null);

  const set = (name: string, value: string | null) => {
    const next = new URLSearchParams(params);
    if (value) {
      next.set(name, value);
    } else {
      next.delete(name);
    }
    if (name !== "page") {
      next.delete("page");
    }
    setParams(next);
  };
  const close = () => setActing(null);
  const refresh = () => invalidateAdmin(queryClient);

  return (
    <Stack>
      <Group justify="space-between" align="flex-end">
        <Group>
          <Select label="Role" placeholder="Any role" clearable w={160} value={role ?? null}
            data={["admin", "reviewer", "viewer", "service"]} onChange={(value) => set("role", value)}
            comboboxProps={{ withinPortal: true }} />
          <Select label="Active" placeholder="Active and inactive" clearable w={200} value={activeParam}
            data={[{ value: "true", label: "Active only" }, { value: "false", label: "Inactive only" }]}
            onChange={(value) => set("active", value)} comboboxProps={{ withinPortal: true }} />
        </Group>
        <Button onClick={() => setCreating(true)}>Create user</Button>
      </Group>

      <ProblemAlert error={list.error} />
      {list.isPending && <Loader aria-label="Loading" />}
      {list.data && list.data.items.length === 0 && <Text c="dimmed">No users match.</Text>}
      {list.data && list.data.items.length > 0 && (
        <Table striped verticalSpacing="xs" aria-label="Users">
          <Table.Thead>
            <Table.Tr>
              <Table.Th><HelpHeader page="admin" term="User" /></Table.Th>
              <Table.Th><HelpHeader page="admin" term="Role" /></Table.Th>
              <Table.Th><HelpHeader page="admin" term="Status" /></Table.Th>
              <Table.Th><HelpHeader page="admin" term="Created" /></Table.Th>
              <Table.Th><HelpHeader page="admin" term="Actions" /></Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {list.data.items.map((user) => (
              <Table.Tr key={user.id}>
                <Table.Td>
                  <Text size="sm" fw={500}>{user.displayName}{me?.id === user.id && <Text span size="xs" c="dimmed"> (you)</Text>}</Text>
                  <Text size="xs" c="dimmed">{user.email}</Text>
                </Table.Td>
                <Table.Td>
                  <Term page="admin" term="Role badge" badge>
                    <Badge size="sm" color={ROLE_COLOR[user.role ?? "viewer"]}>{user.role}</Badge>
                  </Term>
                </Table.Td>
                <Table.Td><UserStatus user={user} /></Table.Td>
                <Table.Td><Text size="xs">{formatDate(user.createdAt)}</Text></Table.Td>
                <Table.Td>
                  <Group gap={4}>
                    <RowButton label="Change role" reason={blocked("role", user, me)}
                      onClick={() => setActing({ action: "role", user })} />
                    {user.active ? (
                      <RowButton label="Deactivate" color="red" reason={blocked("deactivate", user, me)}
                        onClick={() => setActing({ action: "deactivate", user })} />
                    ) : (
                      <RowButton label="Reactivate" color="green" reason={null}
                        onClick={() => setActing({ action: "reactivate", user })} />
                    )}
                    <RowButton label="Reset password" reason={blocked("reset", user, me)}
                      onClick={() => setActing({ action: "reset", user })} />
                    {(user.locked || user.failedLoginCount > 0) && (
                      <RowButton label="Unlock" color="orange" reason={null}
                        onClick={() => setActing({ action: "unlock", user })} />
                    )}
                    <RowButton label="History" color="gray" reason={null}
                      onClick={() => setActing({ action: "history", user })} />
                  </Group>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}
      {list.data && list.data.totalPages > 1 && (
        <Pagination total={list.data.totalPages} value={page} onChange={(next) => set("page", String(next))} />
      )}

      <CreateUserDialog opened={creating} onClose={() => setCreating(false)} onCreated={(created) => {
        void refresh();
        setSecret({
          title: "User created",
          label: `Temporary password for ${created.user ? who(created.user) : "the new user"}:`,
          value: created.temporaryPassword ?? "",
          next: "Pass it on safely (not by the same channel as the email address). At the first login they must "
            + "choose their own password.",
        });
      }} />
      <ChangeRoleDialog user={acting?.action === "role" ? acting.user : null} me={me} onClose={close} onDone={refresh} />
      <ConfirmDialog opened={acting?.action === "deactivate"} title="Deactivate user" confirmLabel="Deactivate" color="red"
        onClose={close} onConfirm={async () => {
          await must(fetchClient.POST("/api/admin/users/{id}/deactivate", { params: { path: { id: acting!.user.id } } }));
          await refresh();
        }}>
        <Text size="sm">Deactivate <b>{acting && who(acting.user)}</b>?</Text>
        <Text size="sm">
          They can no longer log in and their open sessions end at once{acting?.user.role === "service"
            ? "; the service account's API keys stop working" : ""}. Nothing is deleted: their decisions and history
          stay, and you can reactivate them later.
        </Text>
      </ConfirmDialog>
      <ConfirmDialog opened={acting?.action === "reactivate"} title="Reactivate user" confirmLabel="Reactivate" color="green"
        onClose={close} onConfirm={async () => {
          await must(fetchClient.POST("/api/admin/users/{id}/reactivate", { params: { path: { id: acting!.user.id } } }));
          await refresh();
        }}>
        <Text size="sm">Reactivate <b>{acting && who(acting.user)}</b>?</Text>
        <Text size="sm">They can log in again with their current password (or their API keys work again).</Text>
      </ConfirmDialog>
      <ConfirmDialog opened={acting?.action === "reset"} title="Reset password" confirmLabel="Reset password" color="orange"
        onClose={close} onConfirm={async () => {
          const user = acting!.user;
          const reset = await must(fetchClient.POST("/api/admin/users/{id}/reset-password", { params: { path: { id: user.id } } }));
          await refresh();
          setSecret({
            title: "Password reset",
            label: `New temporary password for ${who(user)}:`,
            value: reset.temporaryPassword ?? "",
            next: "Their sessions have ended. At the next login they must choose their own password.",
          });
        }}>
        <Text size="sm">Reset the password of <b>{acting && who(acting.user)}</b>?</Text>
        <Text size="sm">
          Their current password stops working and their open sessions end. You get a temporary password, shown once,
          to pass on; at the next login they must choose their own.
        </Text>
      </ConfirmDialog>
      <ConfirmDialog opened={acting?.action === "unlock"} title="Unlock user" confirmLabel="Unlock" color="orange"
        onClose={close} onConfirm={async () => {
          await must(fetchClient.POST("/api/admin/users/{id}/unlock", { params: { path: { id: acting!.user.id } } }));
          await refresh();
        }}>
        <Text size="sm">Unlock <b>{acting && who(acting.user)}</b>?</Text>
        <Text size="sm">
          {acting?.user.locked ? `Locked until ${formatDateTime(acting.user.lockedUntil)} after 5 wrong passwords in a row. `
            : `${acting?.user.failedLoginCount ?? 0} wrong password(s) in a row so far. `}
          Unlocking ends the lockout now and resets the count. If the wrong passwords weren't theirs, consider a
          password reset instead.
        </Text>
      </ConfirmDialog>
      <UserHistoryDialog user={acting?.action === "history" ? acting.user : null} onClose={close} />
      <SecretDialog secret={secret} onClose={() => setSecret(null)} />
    </Stack>
  );
}

function CreateUserDialog({ opened, onClose, onCreated }: {
  opened: boolean;
  onClose: () => void;
  onCreated: (created: components["schemas"]["UserWithTemporaryPassword"]) => void;
}) {
  const [email, setEmail] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [role, setRole] = useState<PersonRole>("reviewer");
  const close = () => {
    setEmail("");
    setDisplayName("");
    setRole("reviewer");
    onClose();
  };
  return (
    <ConfirmDialog opened={opened} title="Create user" confirmLabel="Create user"
      disabled={email.trim() === "" || displayName.trim() === ""} onClose={close}
      onConfirm={async () => {
        const created = await must(fetchClient.POST("/api/admin/users", {
          body: { email: email.trim(), displayName: displayName.trim(), role },
        }));
        onCreated(created);
      }}>
      <TextInput label="Email" description="The login name; unique (upper and lower case count as the same)" required
        value={email} onChange={(event) => setEmail(event.currentTarget.value)} />
      <TextInput label="Display name" description="Shown on decisions and in histories" required
        value={displayName} onChange={(event) => setDisplayName(event.currentTarget.value)} />
      <Select label="Role" value={role} allowDeselect={false} comboboxProps={{ withinPortal: true }}
        data={PERSON_ROLES.map((value) => ({ value, label: value }))}
        onChange={(value) => value && setRole(value as PersonRole)} />
      <Text size="xs" c="dimmed">{role}: {ROLE_RIGHTS[role]}.</Text>
      <Text size="sm">
        A temporary password is created and shown once, after this. Service accounts are created on the Service
        accounts tab.
      </Text>
    </ConfirmDialog>
  );
}

function ChangeRoleDialog({ user, me, onClose, onDone }: {
  user: UserItem | null;
  me: Me | null;
  onClose: () => void;
  onDone: () => Promise<unknown>;
}) {
  const [role, setRole] = useState<PersonRole | null>(null);
  const current = user?.role as PersonRole | undefined;
  const chosen = role ?? current ?? "viewer";
  const self = user !== null && me?.id === user.id;
  const close = () => {
    setRole(null);
    onClose();
  };
  return (
    <ConfirmDialog opened={user !== null} title="Change role" confirmLabel="Change role" disabled={chosen === current}
      onClose={close} onConfirm={async () => {
        await must(fetchClient.POST("/api/admin/users/{id}/role", { params: { path: { id: user!.id } }, body: { role: chosen } }));
        await onDone();
      }}>
      <Text size="sm">Role of <b>{user && who(user)}</b>, now <b>{current}</b>:</Text>
      <Select label="New role" value={chosen} allowDeselect={false} comboboxProps={{ withinPortal: true }}
        data={PERSON_ROLES.map((value) => ({ value, label: value }))}
        onChange={(value) => value && setRole(value as PersonRole)} />
      <Text size="xs" c="dimmed">{chosen}: {ROLE_RIGHTS[chosen]}.</Text>
      <Text size="sm">Their open sessions end; they log in again with the new rights.</Text>
      {self && chosen !== "admin" && (
        <Text size="sm" c="red.8">
          This is you: you lose the admin rights at once and are logged out. RegBridge refuses it if you are the last
          active admin.
        </Text>
      )}
    </ConfirmDialog>
  );
}

function UserHistoryDialog({ user, onClose }: { user: UserItem | null; onClose: () => void }) {
  const history = $api.useQuery("get", "/api/admin/users/{id}/history", { params: { path: { id: user?.id ?? "" } } },
    { enabled: user !== null });
  return (
    <Modal opened={user !== null} onClose={onClose} lockScroll={false} size="lg"
      title={user ? `History of ${user.displayName}` : "History"}>
      <Stack>
        <Text size="xs" c="dimmed">
          From the audit log (written by the database itself): who changed what and when, oldest first. Failed logins
          have no actor: nobody is logged in yet.
        </Text>
        <ProblemAlert error={history.error} />
        {history.isPending && <Loader size="sm" aria-label="Loading" />}
        {history.data && <HistoryTimeline events={history.data.events} noActor="no actor (a login attempt or the seed)" />}
      </Stack>
    </Modal>
  );
}
