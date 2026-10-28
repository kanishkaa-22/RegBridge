import { useState } from "react";
import {
  Alert, Anchor, Badge, Box, Card, Group, List, Loader, Stack, Text, Title,
} from "@mantine/core";
import { Link, useParams } from "react-router";
import { $api } from "../api/client";
import { formatDateTime } from "../app/format";
import { useAuth } from "../auth/AuthProvider";
import { ProblemAlert } from "../components/ProblemAlert";
import { ReasonButton } from "../components/ReasonButton";
import { findValue, parseConflict, type Conflict, type Range } from "../mapping/conflicts";
import { decisionBlock } from "../mapping/decision";
import { DecisionDialog, type Decision } from "../mapping/DecisionDialog";
import { useVisibleSeconds } from "../mapping/visibleTime";
import { FlagBadges, flagLook } from "../mapping/flags";
import { HighlightedText } from "../mapping/HighlightedText";
import { HistoryTimeline } from "../mapping/HistoryTimeline";
import { GuideButton, Term } from "../help/PageGuide";
import { detailExample } from "../help/pageGuides";
import { ContextBlock } from "../components/ContextBlock";

/** Where each conflicting value sits in the two texts, and whether it was found as written. */
export function conflictHighlights(conflicts: Conflict[], requirementText: string, artifactText: string) {
  const requirement: Range[] = [];
  const artifact: Range[] = [];
  const found = conflicts.map((conflict) => {
    const inRequirement = findValue(requirementText, conflict.requirementValue);
    const inArtifact = findValue(artifactText, conflict.artifactValue);
    requirement.push(...inRequirement.ranges);
    artifact.push(...inArtifact.ranges);
    return { conflict, inRequirement, inArtifact };
  });
  return { requirement, artifact, found };
}

function whereFound(result: { ranges: Range[]; exact: boolean }) {
  return result.ranges.length === 0 ? " (not found in the text)" : result.exact ? "" : " (written differently in the text, marked)";
}

/**
 * One mapping (3 requests: the mapping, its history, the artifact version with its text): the requirement's verbatim
 * text and the artifact's text side by side, conflicting figures from the
 * AI's flags marked in both, the AI's rationale, the decision (or the buttons to make it) and the full history.
 */
export function MappingDetailPage() {
  // the visible time since this mapping was opened, sent with the decision (a hook: before any early return)
  const visibleSeconds = useVisibleSeconds();
  const { id = "" } = useParams();
  const { user } = useAuth();
  const [decision, setDecision] = useState<Decision | null>(null);
  const mapping = $api.useQuery("get", "/api/mappings/{id}", { params: { path: { id } } });
  const history = $api.useQuery("get", "/api/mappings/{id}/history", { params: { path: { id } } });
  const artifactId = mapping.data?.artifact?.id ?? "";
  const artifact = $api.useQuery("get", "/api/artifacts/{id}", { params: { path: { id: artifactId } } },
    { enabled: artifactId !== "" });

  if (mapping.error) {
    return <ProblemAlert error={mapping.error} />;
  }
  if (!mapping.data) {
    return <Loader aria-label="Loading" />;
  }
  const item = mapping.data;
  const requirementText = item.requirement?.verbatimText ?? "";
  const artifactText = artifact.data?.body ?? "";
  const conflicts = item.flags.map(parseConflict).filter((c): c is Conflict => c !== null);
  const marks = conflictHighlights(conflicts, requirementText, artifactText);
  const block = decisionBlock(user, item);

  return (
    <Stack>
      <Anchor component={Link} to="/queue" size="sm">Back to the review queue</Anchor>
      <Group justify="space-between" align="flex-start">
        <div>
          <Group gap="sm" align="center">
            <Title order={2}>
              {item.requirement?.section} with {item.artifact?.code} v{item.artifact?.version}
            </Title>
            <GuideButton id="mappingDetail" example={detailExample(item)} />
          </Group>
          <Group gap="xs" mt={4}>
            <Term page="mappingDetail" term="Status badge" badge>
              <Badge color={item.status === "approved" ? "green" : item.status === "rejected" ? "red" : "yellow"}>
                {item.status}
              </Badge>
            </Term>
            <Term page="mappingDetail" term="Origin badge" badge>
              <Badge variant="outline">{(item.origin ?? "unknown").replace("_", " ")}</Badge>
            </Term>
            {item.suggestion && (
              <Text size="sm" c="dimmed">
                <Term page="mappingDetail" term="Model and confidence">
                  {item.suggestion.model} {item.suggestion.modelVersion}
                  {item.confidence != null && `, confidence ${Math.round(item.confidence * 100)}%`}
                </Term>
              </Text>
            )}
          </Group>
        </div>
        {(block.allowed || block.showButtons) && (
          <Group>
            <ReasonButton color="green" reason={block.allowed ? null : block.reason} onClick={() => setDecision("approve")}>
              Approve
            </ReasonButton>
            <ReasonButton color="red" variant="light" reason={block.allowed ? null : block.reason}
              onClick={() => setDecision("reject")}>
              Reject
            </ReasonButton>
          </Group>
        )}
      </Group>
      {!block.allowed && block.showButtons && <Alert color="gray">{block.reason}</Alert>}
      {item.status !== "pending" && (
        <Alert color={item.status === "approved" ? "green" : "red"} title={`${item.status} by ${item.reviewerName ?? "?"}`}>
          {formatDateTime(item.reviewedAt)}
          {item.comment && <Text size="sm" mt={4}>"{item.comment}"</Text>}
        </Alert>
      )}

      {conflicts.length > 0 && (
        <Alert color="red" title="Conflicting figures (marked in both texts)">
          <List size="sm">
            {marks.found.map(({ conflict, inRequirement, inArtifact }) => (
              <List.Item key={conflict.artifactValue + conflict.requirementValue}>
                The artifact says <b>{conflict.artifactValue}</b>{whereFound(inArtifact)}, the requirement says{" "}
                <b>{conflict.requirementValue}</b>{whereFound(inRequirement)}.
              </List.Item>
            ))}
          </List>
          <Text size="xs" mt={4}>An artifact that conflicts with the requirement is rejected, so coverage shows the gap.</Text>
        </Alert>
      )}

      {/* a plain CSS grid: Mantine's Grid writes its variables through a style element, which the CSP blocks */}
      <Box style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(320px, 1fr))", gap: 16 }}>
        <Card withBorder>
            <Text size="xs" c="dimmed" tt="uppercase">Requirement (verbatim)</Text>
            <Text fw={600}>
              <Term page="mappingDetail" term="Citation">{item.requirement?.regulationCitation}</Term>, {item.requirement?.section}
            </Text>
            {item.requirement && !item.requirement.current && (
              <Term page="mappingDetail" term="Superseded wording" badge>
                <Badge color="orange" variant="light" my={4}>Superseded wording</Badge>
              </Term>
            )}
            <ContextBlock context={item.requirement?.context ?? []} page="mappingDetail" />
            <HighlightedText text={requirementText} ranges={marks.requirement} label="Conflicting figure" />
        </Card>
        <Card withBorder>
            <Text size="xs" c="dimmed" tt="uppercase">Artifact</Text>
            <Text fw={600}>
              {item.artifact?.code} v{item.artifact?.version}: {item.artifact?.title}
            </Text>
            <Text size="xs" c="dimmed">{item.artifact?.productCode} - {item.artifact?.type}</Text>
            <ProblemAlert error={artifact.error} />
            {artifact.isPending ? <Loader size="sm" aria-label="Loading" /> : artifactText ? (
              <HighlightedText text={artifactText} ranges={marks.artifact} label="Conflicting figure" />
            ) : (
              <Text size="sm" c="dimmed">No text stored for this artifact.</Text>
            )}
        </Card>
      </Box>

      {(item.rationale || item.flags.length > 0) && (
        <Card withBorder>
          <Title order={4}>Why the AI suggested it</Title>
          {item.rationale && <Text size="sm" mt={4} style={{ whiteSpace: "pre-wrap" }}>{item.rationale}</Text>}
          {item.flags.length > 0 && (
            <Stack gap={4} mt="sm">
              <FlagBadges flags={item.flags} page="mappingDetail" />
              <List size="sm">
                {item.flags.map((flag) => (
                  <List.Item key={flag}>
                    {flag}
                    {flagLook(flag).hint && <Text span size="xs" c="dimmed"> - {flagLook(flag).hint}</Text>}
                  </List.Item>
                ))}
              </List>
            </Stack>
          )}
        </Card>
      )}
      {item.note && (
        <Card withBorder>
          <Text size="sm"><b>Note from {item.createdByName}:</b> {item.note}</Text>
        </Card>
      )}
      {item.carriedForwardFrom && (
        <Text size="sm">
          Carried forward from{" "}
          <Anchor component={Link} to={`/mappings/${item.carriedForwardFrom}`}>an earlier approved mapping</Anchor>.
        </Text>
      )}

      <Card withBorder>
        <Title order={4} mb="sm">History</Title>
        <ProblemAlert error={history.error} />
        {history.data && <HistoryTimeline events={history.data.events} />}
      </Card>
      <DecisionDialog mapping={item} decision={decision} onClose={() => setDecision(null)} reviewSeconds={visibleSeconds} />
    </Stack>
  );
}
