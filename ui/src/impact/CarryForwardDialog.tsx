import { useState } from "react";
import { Anchor, Button, Group, Modal, Stack, Text, Textarea } from "@mantine/core";
import { notifications } from "@mantine/notifications";
import { useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router";
import { $api } from "../api/client";
import type { components } from "../api/schema";
import { ProblemAlert } from "../components/ProblemAlert";

export type ImpactItem = components["schemas"]["ImpactItem"];

/**
 * Propose the earlier decision again on the newest version (wording or artifact). It never approves anything: the
 * new mapping or decision is pending and another reviewer decides it (maker-checker). A not-applicable decision needs a
 * new reason, since the old one was written for the old wording. A pair that already has a mapping is a 409 naming it.
 */
export function CarryForwardDialog({ item, onClose }: { item: ImpactItem | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [text, setText] = useState("");
  const [created, setCreated] = useState<string | null>(null);
  const mapping = $api.useMutation("post", "/api/mappings/{id}/carry-forward");
  const applicability = $api.useMutation("post", "/api/applicability/{id}/carry-forward");
  const isApplicability = item?.source?.kind === "applicability";
  const mutation = isApplicability ? applicability : mapping;
  const missingReason = isApplicability && text.trim() === "";

  function close() {
    mapping.reset();
    applicability.reset();
    setText("");
    setCreated(null);
    onClose();
  }

  async function submit() {
    if (!item?.source?.id || missingReason) {
      return;
    }
    const value = text.trim() === "" ? null : text.trim();
    try {
      const result = isApplicability
        ? await applicability.mutateAsync({ params: { path: { id: item.source.id } }, body: { reason: value } })
        : await mapping.mutateAsync({ params: { path: { id: item.source.id } }, body: { note: value } });
      await queryClient.invalidateQueries({
        predicate: (query) => typeof query.queryKey[1] === "string"
          && (query.queryKey[1].startsWith("/api/impacts") || query.queryKey[1].startsWith("/api/mappings")
            || query.queryKey[1].startsWith("/api/coverage") || query.queryKey[1].startsWith("/api/applicability")),
      });
      notifications.show({ color: "blue", title: "Carried forward", message: "Pending: another reviewer decides it." });
      setCreated(isApplicability ? null : (result as { id: string }).id);
      if (isApplicability) {
        close();
      }
    } catch {
      // shown in the dialog (mutation.error)
    }
  }

  const target = item?.target;
  return (
    <Modal opened={item !== null} onClose={close} lockScroll={false} title="Carry forward" size="lg">
      {item && (
        <Stack>
          <Text size="sm">
            Propose the earlier {isApplicability ? "not-applicable decision" : "approved mapping"} again on{" "}
            <b>{target?.requirement?.section}</b>
            {target?.artifact && <> with <b>{target.artifact.code} v{target.artifact.version}</b></>}. It stays pending until
            another reviewer decides it.
          </Text>
          {created ? (
            <>
              <Text size="sm">
                Created: <Anchor component={Link} to={`/mappings/${created}`} onClick={close}>the new pending mapping</Anchor>.
              </Text>
              <Group justify="flex-end"><Button onClick={close}>Close</Button></Group>
            </>
          ) : (
            <>
              <Textarea
                label={isApplicability ? "Reason for the new wording (required)" : "Note (optional)"}
                autosize
                minRows={2}
                value={text}
                onChange={(event) => setText(event.currentTarget.value)}
              />
              <ProblemAlert error={mutation.error} />
              <Group justify="flex-end">
                <Button variant="default" onClick={close}>Cancel</Button>
                <Button loading={mutation.isPending} disabled={missingReason} onClick={submit}>Carry forward</Button>
              </Group>
            </>
          )}
        </Stack>
      )}
    </Modal>
  );
}
