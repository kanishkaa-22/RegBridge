import { useState, type FormEvent } from "react";
import { Alert, Button, Center, Group, List, Paper, PasswordInput, Stack, Title } from "@mantine/core";
import { useNavigate } from "react-router";
import { fetchClient } from "../api/client";
import { useAuth } from "../auth/AuthProvider";
import { ProblemAlert } from "../components/ProblemAlert";

export const MIN_LENGTH = 12;
export const MAX_LENGTH = 64;

/** Characters as people count them (an emoji is one), like the server's rule. */
export function characterCount(text: string): number {
  return [...text].length;
}

/**
 * The user's own password. After a temporary one (admin create or reset) this is the only page they can use. The
 * server ends every session of the user afterwards, this one too, so they log in again with the new password.
 */
export function ChangePasswordPage() {
  const { user, sessionGone } = useAuth();
  const navigate = useNavigate();
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [repeat, setRepeat] = useState("");
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  const forced = user?.mustChangePassword === true;
  const length = characterCount(next);
  const localProblem =
    next.length === 0
      ? null
      : length < MIN_LENGTH || length > MAX_LENGTH
        ? `Use ${MIN_LENGTH} to ${MAX_LENGTH} characters (now ${length}).`
        : repeat.length > 0 && repeat !== next
          ? "The two new passwords differ."
          : null;

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (localProblem || repeat !== next) {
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
      <Paper withBorder shadow="sm" p="xl" w={420} radius="md">
        <form onSubmit={submit}>
          <Stack>
            <Title order={3}>{forced ? "Set your own password" : "Change password"}</Title>
            {forced && (
              <Alert color="blue" role="status">
                You logged in with a temporary password. Choose your own before you continue.
              </Alert>
            )}
            <PasswordInput
              label={forced ? "Temporary password" : "Current password"}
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
            <PasswordInput
              label="Repeat the new password"
              autoComplete="new-password"
              required
              value={repeat}
              onChange={(event) => setRepeat(event.currentTarget.value)}
              error={localProblem}
            />
            <List size="xs" c="dimmed">
              <List.Item>
                {MIN_LENGTH} to {MAX_LENGTH} characters; a long phrase is better than symbols
              </List.Item>
              <List.Item>Not your email, not the published demo password</List.Item>
              <List.Item>Afterwards you log in again with the new password</List.Item>
            </List>
            <ProblemAlert error={error} />
            <Group justify="flex-end">
              {!forced && (
                <Button variant="default" onClick={() => navigate(-1)}>
                  Cancel
                </Button>
              )}
              <Button type="submit" loading={busy} disabled={!!localProblem || next.length === 0 || repeat !== next}>
                Change password
              </Button>
            </Group>
          </Stack>
        </form>
      </Paper>
    </Center>
  );
}
