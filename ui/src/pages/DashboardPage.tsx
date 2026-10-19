import { Anchor, Badge, Box, Card, Group, Loader, Progress, Stack, Table, Text, Title } from "@mantine/core";
import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { $api, fetchClient } from "../api/client";
import { totalsByModelVersion, type RunSummary } from "../ai/byModel";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { ProblemAlert } from "../components/ProblemAlert";
import { HelpHeader, PageGuide } from "../help/PageGuide";
import { dashboardExample } from "../help/pageGuides";

/** Every run (100 per request), for the AI card. */
async function allRuns(): Promise<RunSummary[]> {
  const runs: RunSummary[] = [];
  for (let page = 0; ; page++) {
    const { data, error } = await fetchClient.GET("/api/suggestion-runs", { params: { query: { page, size: 100 } } });
    if (error || !data) {
      throw error ?? new Error("no runs");
    }
    runs.push(...data.items);
    if (!data.hasNext) {
      return runs;
    }
  }
}

const percent = (part: number, total: number) => (total > 0 ? (part / total) * 100 : 0);

function ReviewCard() {
  const pending = $api.useQuery("get", "/api/mappings", { params: { query: { status: "pending", page: 0, size: 1 } } });
  const audit = $api.useQuery("get", "/api/mappings", {
    params: { query: { status: "pending", flag: "audit", page: 0, size: 1 } },
  });
  return (
    <Card withBorder>
      <Title order={4}>Review</Title>
      <ProblemAlert error={pending.error} />
      <Text size="xl" fw={700}>{pending.data?.totalItems ?? "-"}</Text>
      <Text size="sm" c="dimmed">mappings waiting for a decision</Text>
      {(audit.data?.totalItems ?? 0) > 0 && (
        <Text size="sm" mt="xs">
          <Badge color="blue" mr={4}>{audit.data?.totalItems}</Badge> in the audit sample: decide these first.
        </Text>
      )}
      <Anchor component={Link} to="/queue" size="sm" mt="xs">Open the review queue</Anchor>
    </Card>
  );
}

function CoverageCard() {
  const summary = $api.useQuery("get", "/api/coverage/summary", {});
  const cells = summary.data?.cells;
  const total = cells?.total ?? 0;
  return (
    <Card withBorder>
      <Title order={4}>Coverage</Title>
      <ProblemAlert error={summary.error} />
      {cells ? (
        <Stack gap={6}>
          <Text size="sm" c="dimmed">{total} requirement x product cells, as of today</Text>
          <Progress.Root size="xl" aria-label="Coverage">
            <Progress.Section value={percent(cells.covered, total)} color="green" title={`${cells.covered} covered`} />
            <Progress.Section value={percent(cells.pending, total)} color="yellow" title={`${cells.pending} pending`} />
            <Progress.Section value={percent(cells.uncovered, total)} color="red" title={`${cells.uncovered} uncovered`} />
            <Progress.Section value={percent(cells.notApplicable, total)} color="gray"
              title={`${cells.notApplicable} not applicable`} />
          </Progress.Root>
          <Group gap="xs">
            <Badge color="green" variant="light">{cells.covered} covered</Badge>
            <Badge color="yellow" variant="light">{cells.pending} pending</Badge>
            <Badge color="red" variant="light">{cells.uncovered} uncovered</Badge>
            <Badge color="gray" variant="light">{cells.notApplicable} not applicable</Badge>
          </Group>
          {(summary.data?.applicability?.notApplicableWithApprovedMappings ?? 0) > 0 && (
            <Text size="sm" c="orange.8">
              {summary.data?.applicability?.notApplicableWithApprovedMappings} cells are not applicable but have approved
              mappings.
            </Text>
          )}
          <Anchor component={Link} to="/coverage" size="sm">Open the coverage matrix</Anchor>
        </Stack>
      ) : !summary.error && <Loader size="sm" aria-label="Loading" />}
    </Card>
  );
}

function ImpactCard() {
  const summary = $api.useQuery("get", "/api/impacts/summary", {});
  const data = summary.data;
  return (
    <Card withBorder>
      <Title order={4}>Change impacts</Title>
      <ProblemAlert error={summary.error} />
      {data ? (
        <Stack gap={6}>
          <Text size="xl" fw={700}>{data.open}</Text>
          <Text size="sm" c="dimmed">decisions to look at again after a regulation or artifact changed ({data.resolved} resolved)</Text>
          <Group gap="xs">
            <Badge color="red" variant="light">{data.openByUrgency?.overdue ?? 0} overdue</Badge>
            <Badge color="orange" variant="light">{data.openByUrgency?.due_soon ?? 0} due soon</Badge>
            <Badge color="blue" variant="light">{data.openByUrgency?.upcoming ?? 0} upcoming</Badge>
          </Group>
          <Anchor component={Link} to="/impacts" size="sm">Open the change impacts</Anchor>
        </Stack>
      ) : !summary.error && <Loader size="sm" aria-label="Loading" />}
    </Card>
  );
}

function AiCard() {
  const runs = useQuery({ queryKey: ["get", "/api/suggestion-runs", "all"], queryFn: allRuns });
  const totals = runs.data ? totalsByModelVersion(runs.data) : [];
  const pending = totals.reduce((sum, row) => sum + row.pending, 0);
  return (
    // the whole row: the table needs the width
    <Card withBorder style={{ gridColumn: "1 / -1" }}>
      <Title order={4}>AI suggestions</Title>
      <ProblemAlert error={runs.error} />
      {runs.data ? (
        <Stack gap={6}>
          <Text size="sm">
            <b>{pending}</b> AI suggestions waiting for a reviewer.
          </Text>
          <Box style={{ overflowX: "auto" }}>
            <Table fz="sm" aria-label="AI suggestions per model version">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th><HelpHeader page="dashboard" term="Model version" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="dashboard" term="Pending" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="dashboard" term="Approved" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="dashboard" term="Rejected" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="dashboard" term="Approved of decided" /></Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {totals.map((row) => (
                  <Table.Tr key={row.model + row.version}>
                    <Table.Td>{row.model} {row.version}</Table.Td>
                    <Table.Td ta="right">{row.pending}</Table.Td>
                    <Table.Td ta="right">{row.approved}</Table.Td>
                    <Table.Td ta="right">{row.rejected}</Table.Td>
                    <Table.Td ta="right">{row.approvalRate == null ? "-" : `${Math.round(row.approvalRate * 100)}%`}</Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Box>
          <Text size="xs" c="dimmed">
            From the runs' current status. A first look only: the AI is evaluated on the random audit sample.
          </Text>
          <Anchor component={Link} to="/ai-evidence" size="sm">How we know the learning helps</Anchor>
        </Stack>
      ) : !runs.error && <Loader size="sm" aria-label="Loading" />}
    </Card>
  );
}

/** The start page: what waits for review, coverage, change impacts and the AI's track record. */
export function DashboardPage() {
  const { user } = useAuth();
  // the same request as the coverage card's (shared from the cache), for the guide's example
  const coverage = $api.useQuery("get", "/api/coverage/summary", {});
  if (!user) {
    return null;
  }
  return (
    <Stack>
      <Title order={2}>Welcome, {user.displayName}</Title>
      <Text size="sm" c="dimmed">
        Logged in as <b>{user.role}</b>.
        {can(user.role, "review") ? " You can review AI suggestions and decide mappings." : " You can read everything, including the audit histories."}
      </Text>
      <PageGuide id="dashboard" example={dashboardExample(coverage.data?.cells ?? undefined)} />
      {/* a plain CSS grid: Mantine's SimpleGrid writes its variables through a style element, which the CSP blocks */}
      <Box style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(340px, 1fr))", gap: 16 }}>
        <ReviewCard />
        <CoverageCard />
        <ImpactCard />
        <AiCard />
      </Box>
      <Text size="xs" c="dimmed">
        API documentation: <Anchor href="/swagger-ui.html" target="_blank" rel="noopener noreferrer" size="xs">Swagger UI</Anchor>
      </Text>
    </Stack>
  );
}
