import { useState } from "react";
import { Anchor, Badge, Box, Card, Group, Loader, Stack, Table, Text, Textarea, Title } from "@mantine/core";
import { notifications } from "@mantine/notifications";
import { useQueryClient } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { $api, fetchClient } from "../api/client";
import type { components } from "../api/schema";
import { formatDateTime } from "../app/format";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { ConfirmDialog, must } from "../components/dialogs";
import { ProblemAlert } from "../components/ProblemAlert";
import { ReasonButton } from "../components/ReasonButton";
import { GuideButton, HelpHeader, Term } from "../help/PageGuide";
import { importDetailExample } from "../help/pageGuides";
import { WordDiff } from "../impact/WordDiff";
import { IMPORT_STATUS_COLOR } from "./ImportsPage";
import { extractionText, needsSignOff, pageImageUrl, VERBATIM_COLOR, verbatimLabel } from "../imports/verbatim";
import { ContextBlock } from "../components/ContextBlock";

type Batch = components["schemas"]["ImportBatchDetail"];
type Verdict = "confirm" | "reject" | "cancel";
const ACTION_COLOR: Record<string, string> = { new: "green", changed: "orange", unchanged: "gray", retire: "red" };
const MAX_COMMENT = 2000;

/**
 * Who may do what with a pending batch: the creator may only cancel; anyone else (a reviewer) confirms or rejects. An
 * AI-proposed batch can't be cancelled (the AI service never decides): a reviewer rejects it.
 */
export function batchBlocked(batch: Batch, meId: string | undefined, verdict: Verdict): string | null {
  const own = batch.createdBy?.id === meId;
  if (verdict === "cancel") {
    if (batch.origin === "ai_suggested") {
      return "The AI service proposed this import: it can't be cancelled; reject it instead, with a reason.";
    }
    return own ? null : "Only the reviewer who created the import can cancel it; you can reject it instead.";
  }
  return own ? "You created this import: a different reviewer must confirm or reject it (maker-checker)." : null;
}

/** Drops cached imports, requirements, impacts and coverage, so every view shows a confirmed import. */
function invalidate(queryClient: ReturnType<typeof useQueryClient>) {
  return queryClient.invalidateQueries({
    predicate: (query) => typeof query.queryKey[1] === "string"
      && ["/api/imports", "/api/requirements", "/api/impacts", "/api/coverage", "/api/regulations"]
        .some((path) => (query.queryKey[1] as string).startsWith(path)),
  });
}

/**
 * One import batch, the preview before it is confirmed: each section classified (new, changed with its word diff,
 * unchanged, retire) with what a change puts up for reassessment, the sections not in the batch (they stay
 * current), the document, and the decision: a different reviewer confirms or rejects, the creator may cancel.
 */
export function ImportDetailPage() {
  const { id = "" } = useParams();
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const detail = $api.useQuery("get", "/api/imports/{id}", { params: { path: { id } } });
  const [verdict, setVerdict] = useState<Verdict | null>(null);
  const [comment, setComment] = useState("");
  const [reasons, setReasons] = useState<Record<string, string>>({});

  if (detail.error) {
    return <ProblemAlert error={detail.error} />;
  }
  if (!detail.data) {
    return <Loader aria-label="Loading" />;
  }
  const batch = detail.data;
  const reviewer = can(user?.role, "review");
  const pending = batch.status === "pending";
  const close = () => {
    setVerdict(null);
    setComment("");
    setReasons({});
  };
  const toSignOff = batch.items.filter(needsSignOff);
  const signOffMissing = verdict === "confirm"
    && toSignOff.some((item) => (reasons[item.id] ?? "").trim() === "" || (reasons[item.id] ?? "").length > MAX_COMMENT);

  return (
    <Stack>
      <Anchor component={Link} to="/imports" size="sm">Back to the imports</Anchor>
      <Group justify="space-between" align="flex-start">
        <div>
          <Group gap="sm" align="center">
            <Title order={2}>Import into {batch.regulation?.citation ?? batch.newRegulation?.citation}</Title>
            <Term page="importDetail" term="Status badge" badge>
              <Badge variant="light" color={IMPORT_STATUS_COLOR[batch.status ?? ""] ?? "gray"}>{batch.status}</Badge>
            </Term>
            {batch.origin === "ai_suggested" && (
              <Term page="importDetail" term="AI-proposed badge" badge>
                <Badge variant="outline" color="violet">AI-proposed</Badge>
              </Term>
            )}
            <GuideButton id="importDetail" example={importDetailExample(batch)} />
          </Group>
          <Text size="sm" c="dimmed">
            Created by {batch.createdBy?.name}, {formatDateTime(batch.createdAt)}
            {batch.reviewer && ` - ${batch.status} by ${batch.reviewer.name}, ${formatDateTime(batch.reviewedAt)}`}
          </Text>
          {batch.reviewComment && <Text size="sm">"{batch.reviewComment}"</Text>}
        </div>
        {reviewer && pending && (
          <Group>
            <ReasonButton color="green" reason={batchBlocked(batch, user?.id, "confirm")} onClick={() => setVerdict("confirm")}>
              Confirm
            </ReasonButton>
            <ReasonButton color="red" variant="light" reason={batchBlocked(batch, user?.id, "reject")} onClick={() => setVerdict("reject")}>
              Reject
            </ReasonButton>
            <ReasonButton color="gray" variant="light" reason={batchBlocked(batch, user?.id, "cancel")} onClick={() => setVerdict("cancel")}>
              Cancel import
            </ReasonButton>
          </Group>
        )}
      </Group>

      <Card withBorder>
        <Text size="sm">
          <Term page="importDetail" term="Document">Document</Term>:{" "}
          {batch.document ? (
            <>
              <Anchor href={`/api/documents/${batch.document.id}/content`} size="sm">{batch.document.fileName}</Anchor>
              {" "}({Math.ceil((batch.document.sizeBytes ?? 0) / 1024)} KB, SHA-256 {batch.document.sha256?.slice(0, 12)}...)
              {batch.document.sourceUrl && <> - from {batch.document.sourceUrl}</>}
            </>
          ) : "-"}
        </Text>
        <Text size="sm" c="dimmed">
          <Term page="importDetail" term="Text extraction">Text</Term>: {extractionText(batch.document)}
        </Text>
        <Group gap="xs" mt="xs">
          {(["changed", "new", "unchanged", "retire"] as const).map((action) => (
            <Term key={action} page="importDetail" term="Action badge" badge>
              <Badge variant="light" color={ACTION_COLOR[action]}>{batch.counts?.[action] ?? 0} {action === "retire" ? "retired" : action}</Badge>
            </Term>
          ))}
        </Group>
      </Card>

      <Title order={3}>Sections in this import</Title>
      <Box style={{ overflowX: "auto" }}>
        <Table verticalSpacing="sm" aria-label="Sections in this import">
          <Table.Thead>
            <Table.Tr>
              <Table.Th><HelpHeader page="importDetail" term="Section" /></Table.Th>
              <Table.Th><HelpHeader page="importDetail" term="Action" /></Table.Th>
              <Table.Th><HelpHeader page="importDetail" term="Text" /></Table.Th>
              <Table.Th><HelpHeader page="importDetail" term="Verbatim check" /></Table.Th>
              <Table.Th><HelpHeader page="importDetail" term="Impact" /></Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {batch.items.map((item) => (
              <Table.Tr key={item.position}>
                <Table.Td>
                  {item.createdRequirementId ? (
                    <Anchor component={Link} to={`/requirements/${item.createdRequirementId}`} size="sm" fw={500}>{item.section}</Anchor>
                  ) : (
                    <Text size="sm" fw={500}>{item.section}</Text>
                  )}
                </Table.Td>
                <Table.Td>
                  <Term page="importDetail" term="Action badge" badge>
                    <Badge size="sm" variant="light" color={ACTION_COLOR[item.action ?? ""] ?? "gray"}>{item.action}</Badge>
                  </Term>
                </Table.Td>
                <Table.Td maw={640}>
                  <ContextBlock context={item.context} page="importDetail" />
                  {item.action === "changed" && item.diff.length > 0
                    ? <WordDiff diff={item.diff} />
                    : <Text size="sm" style={{ whiteSpace: "pre-wrap" }}>{item.verbatimText}</Text>}
                  {item.makerNote && (
                    <Text size="xs" c="dimmed" mt={4}>
                      <Term page="importDetail" term="Maker's note">Note from {batch.createdBy?.name}</Term>: {item.makerNote}
                    </Text>
                  )}
                </Table.Td>
                <Table.Td maw={320}>
                  <VerbatimCell item={item} batch={batch} />
                </Table.Td>
                <Table.Td>
                  {item.impactPreview ? (
                    <Text size="xs">
                      {item.impactPreview.approvedMappings} approved mapping(s) and {item.impactPreview.confirmedNotApplicable}{" "}
                      not-applicable decision(s) to reassess; {item.impactPreview.pendingMappings} pending mapping(s) on the old wording
                    </Text>
                  ) : <Text size="xs" c="dimmed">-</Text>}
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Box>

      {batch.notInBatch.length > 0 && (
        <Card withBorder>
          <Text size="sm" fw={500}><Term page="importDetail" term="Not in this import">Not in this import</Term> (stay current)</Text>
          <Text size="sm" c="dimmed">{batch.notInBatch.map((section) => section.section).join(", ")}</Text>
        </Card>
      )}

      <ConfirmDialog opened={verdict !== null}
        title={verdict === "confirm" ? "Confirm import" : verdict === "reject" ? "Reject import" : "Cancel import"}
        confirmLabel={verdict === "confirm" ? "Confirm import" : verdict === "reject" ? "Reject import" : "Cancel import"}
        color={verdict === "confirm" ? "green" : verdict === "reject" ? "red" : "gray"}
        disabled={(verdict === "reject" && comment.trim() === "") || comment.length > MAX_COMMENT || signOffMissing}
        onClose={close}
        onConfirm={async () => {
          const path = verdict === "confirm" ? "/api/imports/{id}/confirm"
            : verdict === "reject" ? "/api/imports/{id}/reject" : "/api/imports/{id}/cancel";
          const note = comment.trim() === "" ? null : comment.trim();
          if (verdict === "confirm") {
            await must(fetchClient.POST("/api/imports/{id}/confirm", {
              params: { path: { id: batch.id } },
              body: { comment: note, signOffs: toSignOff.map((item) => ({ itemId: item.id, reason: (reasons[item.id] ?? "").trim() })) },
            }));
          } else {
            await must(fetchClient.POST(path as "/api/imports/{id}/reject" | "/api/imports/{id}/cancel", {
              params: { path: { id: batch.id } }, body: { comment: note },
            }));
          }
          notifications.show({ color: verdict === "confirm" ? "green" : "gray",
            title: verdict === "confirm" ? "Import confirmed" : verdict === "reject" ? "Import rejected" : "Import cancelled",
            message: batch.regulation?.citation ?? "" });
          await invalidate(queryClient);
        }}>
        <Text size="sm">
          {verdict === "confirm"
            ? `Confirming writes the regulation's new state: ${batch.counts?.new ?? 0} new section(s) become current, `
              + `${batch.counts?.changed ?? 0} changed wording(s) supersede the old ones (their decisions become change `
              + `impacts), ${batch.counts?.retire ?? 0} section(s) stop being current. Check the verbatim text against the `
              + "document first: it is stored exactly as entered and never edited."
            : verdict === "reject"
              ? "Rejecting leaves everything as it is; the document can be imported again in a new batch."
              : "Cancelling withdraws your own import; nothing changes, and the document can be imported again."}
        </Text>
        {verdict === "confirm" && toSignOff.length > 0 && (
          <Stack gap="xs" mt="sm">
            <Text size="sm" fw={500}>
              <Term page="importDetail" term="Sign-off">Sign off</Term> what the verbatim check could not confirm
              ({toSignOff.length}): compare each with the document's page, then say why its text is right.
            </Text>
            {toSignOff.map((item) => (
              <Textarea key={item.id} autosize minRows={2}
                label={`${item.section}: ${verbatimLabel(item)} (reason required)`}
                description={item.verbatim?.note ?? undefined}
                value={reasons[item.id] ?? ""}
                onChange={(event) => {
                  const value = event.currentTarget.value;
                  setReasons((current) => ({ ...current, [item.id]: value }));
                }}
                error={(reasons[item.id] ?? "").length > MAX_COMMENT ? `At most ${MAX_COMMENT} characters` : null} />
            ))}
          </Stack>
        )}
        <Textarea label={verdict === "reject" ? "Reason (required)" : "Comment (optional)"} autosize minRows={2}
          value={comment} onChange={(event) => setComment(event.currentTarget.value)}
          error={comment.length > MAX_COMMENT ? `At most ${MAX_COMMENT} characters` : null} />
      </ConfirmDialog>
    </Stack>
  );
}

/** The verbatim check of one item: its badge, the page (as an image, for PDFs), the note, and a sign-off once given. */
function VerbatimCell({ item, batch }: { item: Batch["items"][number]; batch: Batch }) {
  const verbatim = item.verbatim;
  if (!verbatim?.status) {
    return <Text size="xs" c="dimmed">-</Text>;
  }
  const image = pageImageUrl(batch.document, item.page);
  return (
    <Stack gap={4}>
      <Group gap={4}>
        <Term page="importDetail" term="Verbatim badge" badge>
          <Badge size="sm" variant="light" color={VERBATIM_COLOR[verbatim.status] ?? "gray"}>{verbatimLabel(item)}</Badge>
        </Term>
        {verbatim.ocr && (
          <Term page="importDetail" term="OCR badge" badge>
            <Badge size="sm" variant="outline" color="grape">OCR</Badge>
          </Term>
        )}
      </Group>
      {item.correctedFromOcrBy && (
        <Term page="importDetail" term="Corrected from OCR badge" badge>
          <Badge size="sm" variant="light" color="grape">corrected from OCR by {item.correctedFromOcrBy.name}</Badge>
        </Term>
      )}
      {image && (
        <Anchor href={image} target="_blank" rel="noreferrer" size="xs">
          <Term page="importDetail" term="Page image">Page {item.page} as printed</Term>
        </Anchor>
      )}
      {verbatim.note && <Text size="xs" c="dimmed">{verbatim.note}</Text>}
      {verbatim.signOff && (
        <Text size="xs">
          Signed off by {verbatim.signOff.by?.name}, {formatDateTime(verbatim.signOff.at)}: "{verbatim.signOff.reason}"
        </Text>
      )}
    </Stack>
  );
}
