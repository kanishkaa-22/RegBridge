import { useState } from "react";
import { Alert, Button, Code, CopyButton, Group, Modal, Stack, Text } from "@mantine/core";
import { IconAlertTriangle, IconCheck, IconCopy } from "@tabler/icons-react";
import type { useQueryClient } from "@tanstack/react-query";
import { ProblemAlert } from "../components/ProblemAlert";

/** The answer of an openapi-fetch call, or its Problem Detail thrown (shown by ProblemAlert). */
export async function must<T>(request: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> {
  const { data, error, response } = await request;
  if (error || !response.ok) {
    throw error ?? new Error(`HTTP ${response.status}`);
  }
  return data as T;
}

/** Drops every cached admin list and history, so the next view shows the change. */
export function invalidateAdmin(queryClient: ReturnType<typeof useQueryClient>) {
  return queryClient.invalidateQueries({
    predicate: (query) => typeof query.queryKey[1] === "string" && query.queryKey[1].startsWith("/api/admin"),
  });
}

/**
 * Every administration and applicability action goes through one of these: it says what will happen, and nothing
 * happens until the confirm button is pressed. Errors (last active admin, yourself, maker-checker, ...) stay in the
 * dialog, explained by ProblemAlert.
 * The request runs here, not through a cached mutation, so an answer that carries a secret is never kept in a cache.
 */
export function ConfirmDialog({ opened, title, children, confirmLabel, color = "blue", disabled = false, onConfirm, onClose }: {
  opened: boolean;
  title: string;
  children: React.ReactNode;
  confirmLabel: string;
  color?: string;
  disabled?: boolean;
  onConfirm: () => Promise<void>;
  onClose: () => void;
}) {
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const close = () => {
    setError(null);
    onClose();
  };
  async function confirm() {
    setBusy(true);
    setError(null);
    try {
      await onConfirm();
      close();
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal opened={opened} onClose={close} lockScroll={false} title={title} size="lg">
      <Stack>
        {children}
        <ProblemAlert error={error} />
        <Group justify="flex-end">
          <Button variant="default" onClick={close}>Cancel</Button>
          <Button color={color} loading={busy} disabled={disabled} onClick={confirm}>{confirmLabel}</Button>
        </Group>
      </Stack>
    </Modal>
  );
}

export interface Secret {
  title: string;
  /** What the secret is, e.g. "Temporary password for Reviewer D (reviewer.d@example.in)". */
  label: string;
  value: string;
  /** What to do with it. */
  next: string;
}

/**
 * A temporary password or a new API key, shown exactly once: the server keeps only a hash. The owner of this dialog
 * drops the secret from its state when it closes (onClose), so it is gone from the page and from React's memory.
 */
export function SecretDialog({ secret, onClose }: { secret: Secret | null; onClose: () => void }) {
  return (
    <Modal opened={secret !== null} onClose={onClose} lockScroll={false} title={secret?.title} size="lg"
      closeOnClickOutside={false}>
      {secret && (
        <Stack>
          <Text size="sm">{secret.label}</Text>
          <Group gap="xs" wrap="nowrap">
            <Code block style={{ flex: 1, wordBreak: "break-all" }} data-secret>{secret.value}</Code>
            <CopyButton value={secret.value}>
              {({ copied, copy }) => (
                <Button variant="light" color={copied ? "green" : "blue"} onClick={copy}
                  leftSection={copied ? <IconCheck size={16} /> : <IconCopy size={16} />}>
                  {copied ? "Copied" : "Copy"}
                </Button>
              )}
            </CopyButton>
          </Group>
          <Alert color="orange" icon={<IconAlertTriangle size={18} />} title="It won't be shown again">
            RegBridge stores only a hash of it. Copy it now and pass it on safely; if it is lost, create a new one.
          </Alert>
          <Text size="sm">{secret.next}</Text>
          <Group justify="flex-end">
            <Button onClick={onClose}>I have copied it - close</Button>
          </Group>
        </Stack>
      )}
    </Modal>
  );
}
