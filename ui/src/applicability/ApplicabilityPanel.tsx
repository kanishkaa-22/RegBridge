import { useState } from "react";
import { Badge, Box, Button, Group, Loader, Modal, Stack, Table, Text, Textarea } from "@mantine/core";
import { notifications } from "@mantine/notifications";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { $api, fetchClient } from "../api/client";
import type { components } from "../api/schema";
import { formatDate } from "../app/format";
import { useAuth, type Me } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { ConfirmDialog, must } from "../components/dialogs";
import { ProblemAlert } from "../components/ProblemAlert";
import { ReasonButton } from "../components/ReasonButton";
import { HelpHeader, Term } from "../help/PageGuide";
import type { GuideId } from "../help/pageGuides";
import { HistoryTimeline } from "../mapping/HistoryTimeline";

export type Decision = components["schemas"]["ApplicabilityItem"];
type Product = components["schemas"]["ProductListItem"];

export const MAX_REASON = 2000;
const STATUS_COLOR: Record<string, string> = { pending: "yellow", confirmed: "green", rejected: "red" };

/** Every decision record of a requirement (all products, or one), every kind and status (100 per request). */
async function decisionsFor(requirementId: string, productId?: string): Promise<Decision[]> {
  const all: Decision[] = [];
  for (let page = 0; ; page++) {
    const data = await must(fetchClient.GET("/api/applicability", {
      params: { query: { requirementId, productId, page, size: 100, sort: ["createdAt,asc"] } },
    }));
    all.push(...data.items);
    if (!data.hasNext) {
      return all;
    }
  }
}

export interface PairState {
  /** not_applicable = confirmed and not withdrawn; proposed = a pending not-applicable proposal; applies = neither */
  state: "not_applicable" | "proposed" | "applies";
  /** the decision that sets the state (the active one, or the pending proposal) */
  decision: Decision | null;
  /** a pending withdrawal of the active decision */
  withdrawal: Decision | null;
}

/**
 * What applies to one requirement x product now, from its decision records: a confirmed, not withdrawn
 * not-applicable decision (active), else a pending proposal, else it is assumed to apply. One active decision per pair
 * is guaranteed by the database (V5).
 */
export function pairState(decisions: readonly Decision[], productId: string): PairState {
  const own = decisions.filter((d) => d.product?.id === productId);
  const active = own.find((d) => d.kind === "not_applicable" && d.active) ?? null;
  if (active) {
    const withdrawal = own.find((d) => d.kind === "withdrawal" && d.supersedesId === active.id && d.status === "pending");
    return { state: "not_applicable", decision: active, withdrawal: withdrawal ?? null };
  }
  const proposal = own.find((d) => d.kind === "not_applicable" && d.status === "pending") ?? null;
  return { state: proposal ? "proposed" : "applies", decision: proposal, withdrawal: null };
}

/** Why this user may not confirm or reject a pending record, or null (maker-checker: never one's own). */
export function reviewBlocked(decision: Decision, me: Me | null | undefined): string | null {
  return decision.createdBy?.id === me?.id
    ? "You proposed it: another reviewer must confirm or reject it (maker-checker)."
    : null;
}

/** Drops cached applicability, coverage and requirement data, so every view shows the change. */
function invalidate(queryClient: ReturnType<typeof useQueryClient>) {
  return queryClient.invalidateQueries({
    predicate: (query) => typeof query.queryKey[1] === "string"
      && ["/api/applicability", "/api/coverage", "/api/requirements"].some((path) => (query.queryKey[1] as string).startsWith(path)),
  });
}

type Action =
  | { kind: "propose"; product: Product }
  | { kind: "confirm" | "reject"; decision: Decision }
  | { kind: "withdraw"; decision: Decision }
  | { kind: "history"; decision: Decision };

/**
 * Applicability of one requirement: per product, whether it applies (assumed), a proposal waits, or it was confirmed
 * not applicable (and whether a withdrawal waits), with the actions that fit: propose, confirm or reject (never one's
 * own: maker-checker), withdraw, history. Below, every decision record of the requirement.
 */
export function ApplicabilityPanel({ page, requirementId, requirementCurrent, productId, highlight }: {
  page: GuideId;
  requirementId: string;
  /** decisions belong to one wording: only current wording can get a new proposal */
  requirementCurrent: boolean;
  /** only this product (the coverage cell), else every product */
  productId?: string;
  /** a decision to mark (from a link in the review queue) */
  highlight?: string | null;
}) {
  const { user } = useAuth();
  const reviewer = can(user?.role, "review");
  const decisions = useQuery({
    queryKey: ["get", "/api/applicability", "for", requirementId, productId ?? ""],
    queryFn: () => decisionsFor(requirementId, productId),
  });
  const products = $api.useQuery("get", "/api/products", { params: { query: { page: 0, size: 100, sort: ["code,asc"] } } });
  const [action, setAction] = useState<Action | null>(null);

  if (decisions.error || products.error) {
    return <ProblemAlert error={decisions.error ?? products.error} />;
  }
  if (!decisions.data || !products.data) {
    return <Loader size="sm" aria-label="Loading" />;
  }
  const shown = products.data.items.filter((product) => !productId || product.id === productId);
  const close = () => setAction(null);

  return (
    <Stack gap="xs">
      <Box style={{ overflowX: "auto" }}>
        <Table fz="sm" verticalSpacing={6} aria-label="Applicability">
          <Table.Thead>
            <Table.Tr>
              <Table.Th><HelpHeader page={page} term="Product" /></Table.Th>
              <Table.Th><HelpHeader page={page} term="Applicability" /></Table.Th>
              <Table.Th><HelpHeader page={page} term="Applicability actions" /></Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {shown.map((product) => {
              const { state, decision, withdrawal } = pairState(decisions.data, product.id);
              const pending = withdrawal ?? (state === "proposed" ? decision : null);
              return (
                <Table.Tr key={product.id}>
                  <Table.Td><Text size="sm" fw={500}>{product.code}</Text></Table.Td>
                  <Table.Td>
                    <Term page={page} term="Applicability badge" badge>
                      <Badge size="sm" variant="light"
                        color={state === "not_applicable" ? "gray" : state === "proposed" ? "yellow" : "blue"}>
                        {state === "not_applicable" ? "not applicable" : state === "proposed" ? "proposal pending" : "applies (assumed)"}
                      </Badge>
                    </Term>
                    {withdrawal && (
                      <Term page={page} term="Withdrawal pending" badge>
                        <Badge ml={4} size="sm" variant="light" color="orange">withdrawal pending</Badge>
                      </Term>
                    )}
                    {decision?.reason && <Text size="xs" mt={2}>"{decision.reason}"</Text>}
                    {decision && (
                      <Text size="xs" c="dimmed">
                        {state === "not_applicable"
                          ? `Proposed by ${decision.createdBy?.name}, confirmed by ${decision.reviewer?.name}, ${formatDate(decision.reviewedAt)}`
                          : `Proposed by ${decision.createdBy?.name}, ${formatDate(decision.createdAt)}`}
                      </Text>
                    )}
                  </Table.Td>
                  <Table.Td>
                    <Group gap={4}>
                      {reviewer && state === "applies" && (
                        <ReasonButton size="compact-xs" variant="light"
                          reason={requirementCurrent ? null
                            : "This wording has been replaced: decide applicability on the current wording."}
                          onClick={() => setAction({ kind: "propose", product })}>
                          Propose not applicable
                        </ReasonButton>
                      )}
                      {reviewer && pending && (
                        <>
                          <ReasonButton size="compact-xs" color="green" variant="light" reason={reviewBlocked(pending, user)}
                            onClick={() => setAction({ kind: "confirm", decision: pending })}>
                            {pending.kind === "withdrawal" ? "Confirm withdrawal" : "Confirm"}
                          </ReasonButton>
                          <ReasonButton size="compact-xs" color="red" variant="light" reason={reviewBlocked(pending, user)}
                            onClick={() => setAction({ kind: "reject", decision: pending })}>
                            {pending.kind === "withdrawal" ? "Reject withdrawal" : "Reject"}
                          </ReasonButton>
                        </>
                      )}
                      {reviewer && state === "not_applicable" && !withdrawal && decision && (
                        <Button size="compact-xs" variant="light" color="orange"
                          onClick={() => setAction({ kind: "withdraw", decision })}>
                          Withdraw
                        </Button>
                      )}
                    </Group>
                  </Table.Td>
                </Table.Tr>
              );
            })}
          </Table.Tbody>
        </Table>
      </Box>

      {decisions.data.length > 0 && (
        <Box style={{ overflowX: "auto" }}>
          <Text size="xs" c="dimmed" tt="uppercase" mt="xs">Decision records</Text>
          <Table fz="xs" verticalSpacing={4} aria-label="Decision records">
            <Table.Thead>
              <Table.Tr>
                <Table.Th><HelpHeader page={page} term="Record" /></Table.Th>
                <Table.Th><HelpHeader page={page} term="Record status" /></Table.Th>
                <Table.Th><HelpHeader page={page} term="Reason" /></Table.Th>
                <Table.Th><HelpHeader page={page} term="Proposed" /></Table.Th>
                <Table.Th><HelpHeader page={page} term="Reviewed" /></Table.Th>
                <Table.Th />
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {decisions.data.map((decision) => (
                <Table.Tr key={decision.id} id={`decision-${decision.id}`}
                  bg={decision.id === highlight ? "yellow.1" : undefined} data-highlighted={decision.id === highlight || undefined}>
                  <Table.Td>{decision.kind === "withdrawal" ? "withdrawal" : "not applicable"} - {decision.product?.code}</Table.Td>
                  <Table.Td>
                    <Term page={page} term="Record status badge" badge>
                      <Badge size="xs" variant="light" color={STATUS_COLOR[decision.status ?? ""] ?? "gray"}>{decision.status}</Badge>
                    </Term>
                  </Table.Td>
                  <Table.Td>{decision.reason}</Table.Td>
                  <Table.Td>{decision.createdBy?.name}, {formatDate(decision.createdAt)}</Table.Td>
                  <Table.Td>
                    {decision.reviewer ? `${decision.reviewer.name}, ${formatDate(decision.reviewedAt)}` : "-"}
                    {decision.reviewComment && <Text size="xs" c="dimmed">"{decision.reviewComment}"</Text>}
                  </Table.Td>
                  <Table.Td>
                    <Button size="compact-xs" variant="subtle" color="gray"
                      onClick={() => setAction({ kind: "history", decision })}>History</Button>
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Box>
      )}

      <ProposeDialog requirementId={requirementId} product={action?.kind === "propose" ? action.product : null} onClose={close} />
      <ReviewDialog decision={action?.kind === "confirm" || action?.kind === "reject" ? action.decision : null}
        verdict={action?.kind === "reject" ? "reject" : "confirm"} onClose={close} />
      <WithdrawDialog decision={action?.kind === "withdraw" ? action.decision : null} onClose={close} />
      <DecisionHistory decision={action?.kind === "history" ? action.decision : null} onClose={close} />
    </Stack>
  );
}

function ReasonField({ label, value, onChange, required }: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  required: boolean;
}) {
  return (
    <Textarea label={label} required={required} autosize minRows={3} value={value}
      onChange={(event) => onChange(event.currentTarget.value)}
      error={value.length > MAX_REASON ? `At most ${MAX_REASON} characters (now ${value.length})` : null} />
  );
}

function ProposeDialog({ requirementId, product, onClose }: { requirementId: string; product: Product | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [reason, setReason] = useState("");
  const close = () => {
    setReason("");
    onClose();
  };
  return (
    <ConfirmDialog opened={product !== null} title="Propose: not applicable" confirmLabel="Propose"
      disabled={reason.trim() === "" || reason.length > MAX_REASON} onClose={close}
      onConfirm={async () => {
        await must(fetchClient.POST("/api/applicability", {
          body: { requirementId, productId: product!.id, reason: reason.trim() },
        }));
        notifications.show({ color: "blue", title: "Proposed", message: `Not applicable to ${product!.code}: waits for a second reviewer.` });
        await invalidate(queryClient);
      }}>
      <Text size="sm">
        Propose that this requirement (this wording) does not apply to <b>{product?.code}</b>. Nothing changes until a
        different reviewer confirms it; until then the pair still counts as applying.
      </Text>
      <ReasonField label="Reason (required)" value={reason} onChange={setReason} required />
    </ConfirmDialog>
  );
}

export function ReviewDialog({ decision, verdict, onClose }: {
  decision: Decision | null;
  verdict: "confirm" | "reject";
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const [comment, setComment] = useState("");
  const close = () => {
    setComment("");
    onClose();
  };
  const withdrawal = decision?.kind === "withdrawal";
  const missing = verdict === "reject" && comment.trim() === "";
  return (
    <ConfirmDialog opened={decision !== null}
      title={`${verdict === "confirm" ? "Confirm" : "Reject"} ${withdrawal ? "withdrawal" : "not applicable"}`}
      confirmLabel={verdict === "confirm" ? "Confirm" : "Reject"} color={verdict === "confirm" ? "green" : "red"}
      disabled={missing || comment.length > MAX_REASON} onClose={close}
      onConfirm={async () => {
        const path = verdict === "confirm" ? "/api/applicability/{id}/confirm" : "/api/applicability/{id}/reject";
        await must(fetchClient.POST(path, {
          params: { path: { id: decision!.id } },
          body: { comment: comment.trim() === "" ? null : comment.trim() },
        }));
        notifications.show({ color: verdict === "confirm" ? "green" : "orange", title: verdict === "confirm" ? "Confirmed" : "Rejected",
          message: `${decision!.requirement?.section} - ${decision!.product?.code}` });
        await invalidate(queryClient);
      }}>
      <Text size="sm">
        {withdrawal ? "Withdrawal of the not-applicable decision" : "Not applicable"}: <b>{decision?.requirement?.section}</b>{" "}
        ({decision?.requirement?.citation}) for <b>{decision?.product?.code}</b>, proposed by {decision?.createdBy?.name}:
      </Text>
      <Text size="sm" fs="italic">"{decision?.reason}"</Text>
      <Text size="sm">
        {verdict === "confirm"
          ? withdrawal
            ? "Confirming ends the not-applicable decision: the pair counts as applying again."
            : "Confirming makes it final: the coverage cell becomes not applicable, whatever its mappings."
          : "Rejecting keeps things as they are; the pair can be proposed again later."}
      </Text>
      <ReasonField label={verdict === "reject" ? "Reason (required)" : "Comment (optional)"} value={comment}
        onChange={setComment} required={verdict === "reject"} />
    </ConfirmDialog>
  );
}

function WithdrawDialog({ decision, onClose }: { decision: Decision | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [reason, setReason] = useState("");
  const close = () => {
    setReason("");
    onClose();
  };
  return (
    <ConfirmDialog opened={decision !== null} title="Propose withdrawal" confirmLabel="Propose withdrawal" color="orange"
      disabled={reason.trim() === "" || reason.length > MAX_REASON} onClose={close}
      onConfirm={async () => {
        await must(fetchClient.POST("/api/applicability/{id}/withdraw", {
          params: { path: { id: decision!.id } },
          body: { reason: reason.trim() },
        }));
        notifications.show({ color: "orange", title: "Withdrawal proposed", message: "It waits for a second reviewer." });
        await invalidate(queryClient);
      }}>
      <Text size="sm">
        Propose to withdraw the confirmed decision that <b>{decision?.requirement?.section}</b> does not apply to{" "}
        <b>{decision?.product?.code}</b>. Decisions are final, so this creates a withdrawal record; the decision keeps
        counting until a different reviewer confirms the withdrawal.
      </Text>
      <ReasonField label="Reason (required)" value={reason} onChange={setReason} required />
    </ConfirmDialog>
  );
}

function DecisionHistory({ decision, onClose }: { decision: Decision | null; onClose: () => void }) {
  const history = $api.useQuery("get", "/api/applicability/{id}/history", { params: { path: { id: decision?.id ?? "" } } },
    { enabled: decision !== null });
  return (
    <Modal opened={decision !== null} onClose={onClose} lockScroll={false} size="lg"
      title={decision ? `History: ${decision.kind === "withdrawal" ? "withdrawal" : "not applicable"}, ${decision.requirement?.section}, ${decision.product?.code}` : "History"}>
      <ProblemAlert error={history.error} />
      {history.isPending && <Loader size="sm" aria-label="Loading" />}
      {history.data && <HistoryTimeline events={history.data.events} />}
    </Modal>
  );
}
