import { Anchor, Badge, Box, Card, Group, Loader, Stack, Table, Text, Timeline, Title } from "@mantine/core";
import { Link, useParams, useSearchParams } from "react-router";
import { $api } from "../api/client";
import { ApplicabilityPanel } from "../applicability/ApplicabilityPanel";
import { formatDate } from "../app/format";
import { ProblemAlert } from "../components/ProblemAlert";
import { GuideButton, HelpHeader, Term } from "../help/PageGuide";
import { requirementDetailExample } from "../help/pageGuides";
import { WordDiff } from "../impact/WordDiff";
import { FlagBadges } from "../mapping/flags";
import { ContextBlock } from "../components/ContextBlock";

const STATUS_COLOR: Record<string, string> = { pending: "yellow", approved: "green", rejected: "red" };

/**
 * One requirement: its verbatim text with source and retrieval, every wording of its section (oldest first, each with
 * what changed from the one before), the mappings to it, and its applicability per product with the actions.
 * ?decision= marks a decision record (from the review queue's applicability tab).
 */
export function RequirementDetailPage() {
  const { id = "" } = useParams();
  const [params] = useSearchParams();
  const detail = $api.useQuery("get", "/api/requirements/{id}", { params: { path: { id } } });
  if (detail.error) {
    return <ProblemAlert error={detail.error} />;
  }
  if (!detail.data) {
    return <Loader aria-label="Loading" />;
  }
  const requirement = detail.data;

  return (
    <Stack>
      <Anchor component={Link} to="/requirements" size="sm">Back to the requirements</Anchor>
      <Group gap="sm" align="center">
        <Title order={2}>{requirement.section}</Title>
        {!requirement.current && (
          <Term page="requirementDetail" term="Superseded badge" badge>
            <Badge color="orange" variant="light">superseded</Badge>
          </Term>
        )}
        <GuideButton id="requirementDetail" example={requirementDetailExample(requirement)} />
      </Group>
      <Text size="sm">
        <Term page="requirementDetail" term="Citation">{requirement.regulation?.citation}</Term>
        {requirement.regulation?.title && ` - ${requirement.regulation.title}`}
      </Text>

      <Card withBorder>
        <ContextBlock context={requirement.context} page="requirementDetail" />
        <Text size="xs" c="dimmed" tt="uppercase">
          <Term page="requirementDetail" term="Verbatim text">Verbatim text</Term>
        </Text>
        <Text size="sm" mt={4} style={{ whiteSpace: "pre-wrap" }}>{requirement.verbatimText}</Text>
        <Text size="xs" c="dimmed" mt="sm">
          <Term page="requirementDetail" term="Source">Source</Term>: {requirement.source}
          {requirement.url && <> - <Anchor href={requirement.url} target="_blank" rel="noopener noreferrer" size="xs">{requirement.url}</Anchor></>}
          {" "}- retrieved {formatDate(requirement.retrievalDate)}
        </Text>
      </Card>

      <Card withBorder>
        <Title order={4} mb="xs"><Term page="requirementDetail" term="Version history">Version history</Term></Title>
        {requirement.versions.length <= 1 ? (
          <Text size="sm" c="dimmed">One wording only: it has never been replaced.</Text>
        ) : (
          <Timeline active={requirement.versions.length - 1} bulletSize={14} lineWidth={2}>
            {requirement.versions.map((version, index) => (
              <Timeline.Item key={version.id} title={
                <Group gap={6}>
                  <Text size="sm" fw={500}>
                    {index === 0 ? "First wording" : `Wording ${index + 1}`}, retrieved {formatDate(version.retrievalDate)}
                  </Text>
                  {version.current && (
                    <Term page="requirementDetail" term="Current badge" badge>
                      <Badge size="xs" color="green" variant="light">current</Badge>
                    </Term>
                  )}
                  {version.id !== requirement.id && (
                    <Anchor component={Link} to={`/requirements/${version.id}`} size="xs">open</Anchor>
                  )}
                </Group>
              }>
                {index === 0 ? (
                  <Text size="sm" style={{ whiteSpace: "pre-wrap" }}>{version.verbatimText}</Text>
                ) : (
                  <WordDiff diff={version.changesFromPrevious} />
                )}
              </Timeline.Item>
            ))}
          </Timeline>
        )}
      </Card>

      <Card withBorder>
        <Title order={4} mb="xs"><Term page="requirementDetail" term="Applicability">Applicability</Term></Title>
        <ApplicabilityPanel page="requirementDetail" requirementId={requirement.id} requirementCurrent={requirement.current}
          highlight={params.get("decision")} />
      </Card>

      <Card withBorder>
        <Title order={4} mb="xs">Mappings to this wording</Title>
        {requirement.mappings.length === 0 ? (
          <Text size="sm" c="dimmed">No artifact has been mapped to this wording yet.</Text>
        ) : (
          <Box style={{ overflowX: "auto" }}>
            <Table fz="sm" aria-label="Mappings to this wording">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th><HelpHeader page="requirementDetail" term="Artifact" /></Table.Th>
                  <Table.Th><HelpHeader page="requirementDetail" term="Mapping status" /></Table.Th>
                  <Table.Th><HelpHeader page="requirementDetail" term="Flags" /></Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {requirement.mappings.map((mapping) => (
                  <Table.Tr key={mapping.id}>
                    <Table.Td>
                      <Anchor component={Link} to={`/mappings/${mapping.id}`} size="sm">
                        {mapping.artifact?.code} v{mapping.artifact?.version}
                      </Anchor>
                      <Text size="xs" c="dimmed">{mapping.artifact?.productCode} - {mapping.artifact?.title}</Text>
                    </Table.Td>
                    <Table.Td>
                      <Term page="requirementDetail" term="Mapping status badge" badge>
                        <Badge size="sm" variant="light" color={STATUS_COLOR[mapping.status ?? ""] ?? "gray"}>{mapping.status}</Badge>
                      </Term>
                    </Table.Td>
                    <Table.Td><FlagBadges flags={mapping.flags} page="requirementDetail" /></Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Box>
        )}
      </Card>
    </Stack>
  );
}
