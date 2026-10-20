import { useState, type FormEvent } from "react";
import { Alert, Button, Center, Group, List, Paper, PasswordInput, Stack, Text, ThemeIcon, Title } from "@mantine/core";
import { IconCheck, IconX } from "@tabler/icons-react";
import { useNavigate } from "react-router";
import { fetchClient } from "../api/client";
import { useAuth } from "../auth/AuthProvider";
import { ProblemAlert } from "../components/ProblemAlert";

export const MIN_LENGTH = 12;
export const MAX_LENGTH = 64;
/** BCrypt reads at most 72 bytes; the server refuses longer passwords (in UTF-8) rather than cut them. */
export const MAX_BYTES = 72;

/** Characters as people count them (an emoji is one), like the server's rule. */
export function characterCount(text: string): number {
  return [...text].length;
}

export interface PasswordCheck {
  label: string;
  ok: boolean;
}

/**
 * The server's rules (PasswordPolicy), checked while typing so nobody has to guess. The published demo password is
 * refused by the server only: the page doesn't carry it. The server checks everything again anyway.
 */
export function passwordChecks(next: string, email: string | null | undefined, current: string): PasswordCheck[] {
  const length = characterCount(next);
  const bytes = new TextEncoder().encode(next).length;
  return [
    { label: `${MIN_LENGTH} to ${MAX_LENGTH} characters (now ${length})`, ok: length >= MIN_LENGTH && length <= MAX_LENGTH },
    { label: `At most ${MAX_BYTES} bytes: letters outside A-Z and emoji count more (now ${bytes})`, ok: bytes <= MAX_BYTES },
    {
      label: "Not your email",
      ok: next.trim() !== "" && next.trim().toLowerCase() !== (email ?? "").trim().toLowerCase(),
    },
    { label: "Different from the current password", ok: next !== "" && next !== current },
  ];
}

function Check({ check }: { check: PasswordCheck }) {
  return (
    <List.Item icon={
      <ThemeIcon size={16} radius="xl" color={check.ok ? "green" : "gray"} variant={check.ok ? "filled" : "light"}>
        {check.ok ? <IconCheck size={12} /> : <IconX size={12} />}
      </ThemeIcon>
    }>
      <Text size="xs" c={check.ok ? "green.8" : "dimmed"}>{check.label}</Text>
    </List.Item>
  );
}

/**
 * The user's own password. After a temporary one (admin create or reset) this is the only page they can use. The
 * server ends every session of the user afterwards, this one too, so they log in again with the new password.
 */
export function ChangePasswordPage() {
  const { user, sessionGone, logout } = useAuth();
  const navigate = useNavigate();
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [repeat, setRepeat] = useState("");
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  const forced = user?.mustChangePassword === true;
  const checks = passwordChecks(next, user?.email, current);
  const rulesOk = checks.every((check) => check.ok);
  const mismatch = repeat.length > 0 && repeat !== next ? "The two new passwords differ." : null;

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!rulesOk || repeat !== next) {
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const { error: problem, response } = await fetchClient.POST("/api/auth/password", {
        body: { currentPassword: current, newPassword: next },
      });
      if (problem || !response.ok) {
        setError(problem ?? new Error(`HTTP ${response.status}`));
        return;
      }
      // the server ended every session of this user, this one too: the login page says so
      sessionGone({ kind: "password-changed" });
      navigate("/login", { replace: true });
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Center mih="100vh" bg="gray.0">
      <Paper withBorder shadow="sm" p="xl" w={460} radius="md">
        <form onSubmit={submit}>
          <Stack>
            <Title order={3}>{forced ? "Set your own password" : "Change password"}</Title>
            {forced && (
              <Alert color="blue" role="status" title="You have a temporary password">
                An admin created your account or reset your password. Choose your own before you continue: until then
                RegBridge allows nothing else. Afterwards you log in again with it.
              </Alert>
            )}
            <PasswordInput
              label={forced ? "Temporary password" : "Current password"}
              description={forced ? "The one the admin gave you" : undefined}
              autoComplete="current-password"
              required
              value={current}
              onChange={(event) => setCurrent(event.currentTarget.value)}
            />
            <PasswordInput
              label="New password"
              autoComplete="new-password"
              required
              value={next}
              onChange={(event) => setNext(event.currentTarget.value)}
            />
            <List spacing={2} aria-label="Password rules">
              {checks.map((check) => <Check key={check.label.split(" (")[0]} check={check} />)}
            </List>
            <Text size="xs" c="dimmed">
              Not the published demo password either. A long phrase of ordinary words is easier to remember and
              harder to guess than symbols.
            </Text>
            <PasswordInput
              label="Repeat the new password"
              autoComplete="new-password"
              required
              value={repeat}
              onChange={(event) => setRepeat(event.currentTarget.value)}
              error={mismatch}
            />
            <ProblemAlert error={error} />
            <Text size="xs" c="dimmed">
              Changing it ends all your sessions, in every browser; you then log in again with the new password.
            </Text>
            <Group justify="space-between">
              {forced ? (
                <Button variant="subtle" color="gray" onClick={async () => {
                  await logout();
                  navigate("/login", { replace: true });
                }}>
                  Log out
                </Button>
              ) : (
                <Button variant="default" onClick={() => navigate(-1)}>Cancel</Button>
              )}
              <Button type="submit" loading={busy} disabled={!rulesOk || repeat !== next}>
                Change password
              </Button>
            </Group>
          </Stack>
        </form>
      </Paper>
    </Center>
  );
}
