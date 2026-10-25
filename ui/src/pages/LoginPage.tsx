import { useEffect, useState, type FormEvent } from "react";
import { Alert, Button, Center, Group, Paper, PasswordInput, Stack, Text, TextInput, Title } from "@mantine/core";
import { Navigate, useLocation, useNavigate } from "react-router";
import { ensureCsrf, fetchClient } from "../api/client";
import { isProblem, problemMember, problemName } from "../api/problem";
import { useAuth, type LoginNotice } from "../auth/AuthProvider";
import { ProblemAlert } from "../components/ProblemAlert";
import { EnvironmentBadge, SwitchEnvironmentLink, useEnvironment } from "../app/Environment";

function NoticeAlert({ notice }: { notice: LoginNotice }) {
  if (notice?.kind === "session-ended") {
    return (
      <Alert color="yellow" title="Your session ended" role="status">
        {notice.detail ?? "Log in again to continue."}
      </Alert>
    );
  }
  if (notice?.kind === "logged-out-elsewhere") {
    return (
      <Alert color="blue" title="Logged out" role="status">
        You logged out in another tab of this browser.
      </Alert>
    );
  }
  if (notice?.kind === "password-changed") {
    return (
      <Alert color="green" title="Password changed: log in again" role="status">
        Log in with your new password. For safety, every session of yours has ended, in every browser.
      </Alert>
    );
  }
  return null;
}

/**
 * Email + password. Every failure looks the same (the server says only "login failed"); after too many attempts
 * from this computer the button waits for the Retry-After time.
 */
export function LoginPage() {
  const { user, notice, refresh, clearNotice } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const from = (location.state as { from?: string } | null)?.from ?? "/";

  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const [waitSeconds, setWaitSeconds] = useState(0);
  const environment = useEnvironment().data;

  useEffect(() => {
    if (waitSeconds <= 0) {
      return;
    }
    const timer = setTimeout(() => setWaitSeconds((seconds) => seconds - 1), 1000);
    return () => clearTimeout(timer);
  }, [waitSeconds]);

  if (user) {
    return <Navigate to={user.mustChangePassword ? "/change-password" : from} replace />;
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await ensureCsrf();
      const { data, error: problem } = await fetchClient.POST("/api/auth/login", { body: { email, password } });
      if (problem || !data) {
        setError(problem ?? new Error("empty login response"));
        if (isProblem(problem) && problemName(problem) === "too-many-login-attempts") {
          setWaitSeconds(problemMember<number>(problem, "retryAfterSeconds") ?? 60);
        }
        return;
      }
      clearNotice();
      await refresh();
      navigate(data.mustChangePassword ? "/change-password" : from, { replace: true });
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
      setPassword("");
    }
  }

  return (
    <Center mih="100vh" bg="gray.0">
      <Paper withBorder shadow="sm" p="xl" w={380} radius="md">
        <form onSubmit={submit}>
          <Stack>
            <div>
              <Group gap="sm">
                <Title order={2}>RegBridge</Title>
                <EnvironmentBadge environment={environment} />
              </Group>
              <Text c="dimmed" size="sm">
                IRDAI compliance mapping: log in to review
              </Text>
              <SwitchEnvironmentLink environment={environment} />
            </div>
            <NoticeAlert notice={notice} />
            <TextInput
              label="Email"
              type="email"
              autoComplete="username"
              required
              value={email}
              onChange={(event) => setEmail(event.currentTarget.value)}
            />
            <PasswordInput
              label="Password"
              autoComplete="current-password"
              required
              value={password}
              onChange={(event) => setPassword(event.currentTarget.value)}
            />
            <ProblemAlert error={error} />
            <Button type="submit" loading={busy} disabled={waitSeconds > 0}>
              {waitSeconds > 0 ? `Try again in ${waitSeconds} s` : "Log in"}
            </Button>
          </Stack>
        </form>
      </Paper>
    </Center>
  );
}
