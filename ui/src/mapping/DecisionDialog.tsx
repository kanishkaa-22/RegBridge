import { useState } from "react";
import { Button, Group, Modal, Stack, Text, Textarea } from "@mantine/core";
import { notifications } from "@mantine/notifications";
import { useQueryClient } from "@tanstack/react-query";
import { $api } from "../api/client";
import { isProblem, problemName } from "../api/problem";
import { ProblemAlert } from "../components/ProblemAlert";
import type { MappingItem } from "./decision";

export type Decision = "approve" | "reject";

const MAX_COMMENT = 2000;

/** Drops every cached mapping list, detail and history, so the next view shows the decision. */
export function invalidateMappings(queryClient: ReturnType<typeof useQueryClient>) {
  return queryClient.invalidateQueries({
    predicate: (query) => typeof query.queryKey[1] === "string" && query.queryKey[1].startsWith("/api/mappings"),
  });
}

/**
 * Approve (comment optional) or reject (comment required: the reason goes into the audit trail and the AI's training
 * data). Errors stay in the dialog: e.g. another reviewer decided first (409, with who and when) or maker-checker
 * (403). Scroll locking is off: Mantine's would insert a style element, which the CSP blocks.
 */
export function DecisionDialog({ mapping, decision, onClose, reviewSeconds }: {
  mapping: MappingItem;
  decision: Decision | null;
  onClose: () => void;
  /**
   * How long the reviewer has looked at the mapping (visible seconds), sent with the decision. Only the detail page
   * passes it; decisions from the queue list are not timed. The server keeps plausible values only.
   */
  reviewSeconds?: () => number;
}) {
  const queryClient = useQueryClient();
  const [comment, setComment] = useState("");
  const approve = $api.useMutation("post", "/api/mappings/{id}/approve");
  const reject = $api.useMutation("post", "/api/mappings/{id}/reject");
  const mutation = decision === "reject" ? reject : approve;
  const tooLong = comment.length > MAX_COMMENT;
  const missing = decision === "reject" && comment.trim().length === 0;

  function close() {
    approve.reset();
    reject.reset();
    setComment("");
    onClose();
  }

  async function submit() {
    if (!decision || missing || tooLong) {
      return;
    }
    try {
      await mutation.mutateAsync({
        params: { path: { id: mapping.id } },
        body: { comment: comment.trim() === "" ? null : comment.trim(), reviewSeconds: reviewSeconds ? reviewSeconds() : null },
      });
      notifications.show({
        color: decision === "approve" ? "green" : "orange",
        title: decision === "approve" ? "Approved" : "Rejected",
        message: `${mapping.requirement?.section ?? "Requirement"} - ${mapping.artifact?.code ?? "artifact"} v${mapping.artifact?.version ?? ""}`,
      });
      await invalidateMappings(queryClient);
      close();
    } catch {
      // shown in the dialog (mutation.error)
    }
  }

  const alreadyDecided = isProblem(mutation.error) && problemName(mutation.error) === "mapping-already-decided";

  return (
    <Modal
      opened={decision !== null}
      onClose={close}
      lockScroll={false}
      title={decision === "reject" ? "Reject mapping" : "Approve mapping"}
      size="lg"
    >
      <Stack>
        <Text size="sm">
          <b>{mapping.requirement?.section}</b> ({mapping.requirement?.regulationCitation}) with{" "}
          <b>
            {mapping.artifact?.code} v{mapping.artifact?.version}
          </b>{" "}
          ({mapping.artifact?.productCode}, {mapping.artifact?.type})
        </Text>
        {decision === "approve" && (
          <Text size="sm" c="dimmed">
            Approve only if the artifact addresses the requirement and complies with it.
          </Text>
        )}
        <Textarea
          label={decision === "reject" ? "Reason (required)" : "Comment (optional)"}
          autosize
          minRows={3}
          maxRows={8}
          value={comment}
          onChange={(event) => setComment(event.currentTarget.value)}
          error={tooLong ? `At most ${MAX_COMMENT} characters.` : undefined}
          data-autofocus
        />
        <ProblemAlert error={mutation.error} />
        <Group justify="flex-end">
          {alreadyDecided ? (
            <Button
              onClick={async () => {
                await invalidateMappings(queryClient);
                close();
              }}
            >
              Close and reload
            </Button>
          ) : (
            <>
              <Button variant="default" onClick={close}>
                Cancel
              </Button>
              <Button
                color={decision === "reject" ? "red" : "green"}
                loading={mutation.isPending}
                disabled={missing || tooLong}
                onClick={submit}
              >
                {decision === "reject" ? "Reject" : "Approve"}
              </Button>
            </>
          )}
        </Group>
      </Stack>
    </Modal>
  );
}
