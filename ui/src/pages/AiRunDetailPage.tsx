import { Anchor, Badge, Box, Card, Code, Group, Loader, Stack, Table, Text, Title } from "@mantine/core";
import { Link, useParams } from "react-router";
import { $api } from "../api/client";
import { formatDateTime } from "../app/format";
import { ProblemAlert } from "../components/ProblemAlert";
import { GuideButton, HelpHeader, Term } from "../help/PageGuide";
import { aiRunDetailExample } from "../help/pageGuides";
import { FlagBadges } from "../mapping/flags";

const STATUS_COLOR: Record<string, string> = { pending: "yellow", approved: "green", rejected: "red" };

function Count({ term, value }: { term: string; value: number }) {
  return (
    <div>
      <Text size="xl" fw={700}>{value}</Text>
      <Text size="xs" c="dimmed"><Term page="aiRunDetail" term={term}>{term.toLowerCase()}</Term></Text>
    </div>
  );
}

/**
 * One suggestion run of the AI service (2 statements on the server): what it submitted, created and skipped (by
 * reason), its idempotency key, and each suggestion it created with its status now, linked to the mapping.
 */
export function AiRunDetailPage() {
  const { id = "" } = useParams();
  const detail = $api.useQuery("get", "/api/suggestion-runs/{id}", { params: { path: { id } } });
  if (detail.error) {
    return <ProblemAlert error={detail.error} />;
  }
  if (!detail.data?.run) {
    return <Loader aria-label="Loading" />;
  }
  const { run, mappings } = detail.data;
  const skipped = Object.entries(run.skippedByReason ?? {}).filter(([, count]) => (count ?? 0) > 0);

  return (
    <Stack>
      <Anchor component={Link} to="/ai-runs" size="sm">Back to the AI runs</Anchor>
      <Group gap="sm" align="center">
        <Title order={2}>
          Run of <Term page="aiRunDetail" term="Model version">{run.model} {run.modelVersion}</Term>
        </Title>
        {run.synthetic && (
          <Term page="aiRunDetail" term="Synthetic run" badge>
            <Badge color="orange" variant="light">synthetic</Badge>
          </Term>
        )}
        <GuideButton id="aiRunDetail" example={aiRunDetailExample(run)} />
      </Group>
      <Text size="sm" c="dimmed">{formatDateTime(run.createdAt)}, submitted by {run.createdBy?.name ?? "?"}</Text>

      <Card withBorder>
        <Group gap="xl">
          <Count term="Submitted" value={run.counts?.submitted ?? 0} />
          <Count term="Created" value={run.counts?.created ?? 0} />
          <Count term="Skipped" value={run.counts?.skipped ?? 0} />
          <Count term="Pending" value={run.decided?.pending ?? 0} />
          <Count term="Approved" value={run.decided?.approved ?? 0} />
          <Count term="Rejected" value={run.decided?.rejected ?? 0} />
        </Group>
      </Card>

      <Card withBorder>
        <Title order={4}><Term page="aiRunDetail" term="Skipped by reason">Skipped by reason</Term></Title>
        {skipped.length === 0 ? (
          <Text size="sm" c="dimmed">Nothing skipped: every suggestion was created.</Text>
        ) : (
          <Table fz="sm" aria-label="Skipped by reason" maw={520}>
            <Table.Thead>
              <Table.Tr>
                <Table.Th><HelpHeader page="aiRunDetail" term="Reason" /></Table.Th>
                <Table.Th ta="right"><HelpHeader page="aiRunDetail" term="Count" /></Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {skipped.map(([reason, count]) => (
                <Table.Tr key={reason}>
                  <Table.Td><Term page="aiRunDetail" term={reason}><Code>{reason}</Code></Term></Table.Td>
                  <Table.Td ta="right">{count}</Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        )}
        <Text size="sm" mt="sm">
          <Term page="aiRunDetail" term="Idempotency key">Idempotency key</Term>:{" "}
          {run.idempotencyKey ? <Code>{run.idempotencyKey}</Code> : <Text span c="dimmed">none</Text>}
        </Text>
      </Card>

      <Title order={3}>Suggestions of this run</Title>
      {mappings.length === 0 ? (
        <Text c="dimmed">This run created no suggestions.</Text>
      ) : (
        <Box style={{ overflowX: "auto" }}>
          <Table striped verticalSpacing="xs" aria-label="Suggestions of this run">
            <Table.Thead>
              <Table.Tr>
                <Table.Th><HelpHeader page="aiRunDetail" term="Requirement" /></Table.Th>
                <Table.Th><HelpHeader page="aiRunDetail" term="Artifact" /></Table.Th>
                <Table.Th ta="right"><HelpHeader page="aiRunDetail" term="Confidence" /></Table.Th>
                <Table.Th><HelpHeader page="aiRunDetail" term="Status" /></Table.Th>
                <Table.Th><HelpHeader page="aiRunDetail" term="Flags" /></Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {mappings.map((mapping) => (
                <Table.Tr key={mapping.id}>
                  <Table.Td>
                    <Anchor component={Link} to={`/mappings/${mapping.id}`} size="sm" fw={500}>{mapping.section}</Anchor>
                    {!mapping.requirementCurrent && (
                      <Term page="aiRunDetail" term="Superseded wording" badge>
                        <Badge ml={6} size="xs" color="orange" variant="light">superseded</Badge>
                      </Term>
                    )}
                  </Table.Td>
                  <Table.Td>
                    <Text size="sm">{mapping.artifactCode} v{mapping.artifactVersion}</Text>
                    <Text size="xs" c="dimmed">{mapping.productCode}</Text>
                  </Table.Td>
                  <Table.Td ta="right">{mapping.confidence == null ? "-" : `${Math.round(mapping.confidence * 100)}%`}</Table.Td>
                  <Table.Td>
                    <Term page="aiRunDetail" term="Status badge" badge>
                      <Badge size="sm" variant="light" color={STATUS_COLOR[mapping.status ?? ""] ?? "gray"}>{mapping.status}</Badge>
                    </Term>
                  </Table.Td>
                  <Table.Td><FlagBadges flags={mapping.flags} page="aiRunDetail" /></Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Box>
      )}
    </Stack>
  );
}
