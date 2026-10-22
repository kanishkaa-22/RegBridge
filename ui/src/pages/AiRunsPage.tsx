import { Anchor, Badge, Box, Card, Group, Loader, Pagination, Select, Stack, Table, Text, Title } from "@mantine/core";
import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { $api } from "../api/client";
import { ALL_RUNS_KEY, allRuns, totalsByModelVersion } from "../ai/byModel";
import { formatDateTime } from "../app/format";
import { ProblemAlert } from "../components/ProblemAlert";
import { GuideButton, HelpHeader, Term } from "../help/PageGuide";
import { aiRunsExample, firstLook, reviewTimeText, shareText } from "../help/pageGuides";

const PAGE_SIZE = 20;
const SORTS = { "createdAt,desc": "Newest first", "createdAt,asc": "Oldest first" } as const;
type SortKey = keyof typeof SORTS;

function Synthetic() {
  return (
    <Term page="aiRuns" term="Synthetic run" badge>
      <Badge ml={6} size="xs" color="orange" variant="light">synthetic</Badge>
    </Term>
  );
}

/**
 * The AI's suggestion runs: per model version (from every run's own counts), then each run, newest first, filtered
 * by model and version in the address. A first look at the AI's track record; its real evaluation uses the audit
 * sample (AI evidence).
 */
export function AiRunsPage() {
  const [params, setParams] = useSearchParams();
  const model = params.get("model") ?? undefined;
  const version = params.get("version") ?? undefined;
  const sort: SortKey = (params.get("sort") as SortKey) in SORTS ? (params.get("sort") as SortKey) : "createdAt,desc";
  const page = Math.max(1, Number(params.get("page") ?? "1") || 1);
  const runs = useQuery({ queryKey: ALL_RUNS_KEY, queryFn: allRuns });
  const metrics = $api.useQuery("get", "/api/ai-metrics", {});
  const minimum = metrics.data?.minimumDecisions ?? 10;
  const audit = (model: string, version: string) =>
    metrics.data?.perModelVersion.find((v) => v.model === model && v.modelVersion === version);
  const miss = metrics.data?.missRate;
  const totals = runs.data ? totalsByModelVersion(runs.data) : [];
  const list = $api.useQuery("get", "/api/suggestion-runs", {
    params: { query: { model, modelVersion: version, page: page - 1, size: PAGE_SIZE, sort: [sort] } },
  });
  const set = (name: string, value: string | null) => {
    const next = new URLSearchParams(params);
    if (value) {
      next.set(name, value);
    } else {
      next.delete(name);
    }
    if (name === "model") {
      next.delete("version");
    }
    if (name !== "page") {
      next.delete("page");
    }
    setParams(next);
  };
  const models = [...new Set(totals.map((row) => row.model))];
  const versions = [...new Set(totals.filter((row) => !model || row.model === model).map((row) => row.version))];

  return (
    <Stack>
      <Group gap="sm" align="center">
        <Title order={2}>AI runs</Title>
        <GuideButton id="aiRuns" example={aiRunsExample(totals[0])} />
      </Group>

      <Card withBorder>
        <Title order={4}><Term page="aiRuns" term="Per model version">Per model version</Term></Title>
        <ProblemAlert error={runs.error} />
        {runs.isPending && <Loader size="sm" aria-label="Loading" />}
        {runs.data && totals.length === 0 && <Text c="dimmed">No runs yet.</Text>}
        {totals.length > 0 && (
          <Box style={{ overflowX: "auto" }}>
            <Table fz="sm" aria-label="Per model version">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th><HelpHeader page="aiRuns" term="Model version" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="aiRuns" term="Runs" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="aiRuns" term="Suggested" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="aiRuns" term="Pending" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="aiRuns" term="Approved" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="aiRuns" term="Rejected" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="aiRuns" term="Approved of decided" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="aiRuns" term="Audit precision" /></Table.Th>
                  <Table.Th ta="right"><HelpHeader page="aiRuns" term="Median review time" /></Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {totals.map((row) => (
                  <Table.Tr key={row.model + row.version}>
                    <Table.Td>
                      <Anchor component={Link} size="sm"
                        to={`/ai-runs?model=${encodeURIComponent(row.model)}&version=${encodeURIComponent(row.version)}`}>
                        {row.model} {row.version}
                      </Anchor>
                      {row.synthetic && <Synthetic />}
                    </Table.Td>
                    <Table.Td ta="right">{row.runs}</Table.Td>
                    <Table.Td ta="right">{row.suggested}</Table.Td>
                    <Table.Td ta="right">{row.pending}</Table.Td>
                    <Table.Td ta="right">{row.approved}</Table.Td>
                    <Table.Td ta="right">{row.rejected}</Table.Td>
                    <Table.Td ta="right">{shareText(row.approved, row.approved + row.rejected)}</Table.Td>
                    <Table.Td ta="right">
                      {(() => {
                        const a = audit(row.model, row.version);
                        return a ? firstLook(a.auditApproved, a.auditApproved + a.auditRejected, minimum) : "-";
                      })()}
                    </Table.Td>
                    <Table.Td ta="right">
                      {(() => {
                        const time = audit(row.model, row.version)?.reviewTime;
                        return time ? reviewTimeText(time.medianSeconds, time.timedDecisions, minimum) : "-";
                      })()}
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Box>
        )}
        <ProblemAlert error={metrics.error} />
        {miss && (
          <Group gap="xs" mt="sm" align="baseline">
            <Text size="sm" fw={500}><Term page="aiRuns" term="Miss rate">Miss rate</Term>:</Text>
            <Text size="sm" data-testid="miss-rate">
              {firstLook(miss.manualApproved, miss.manualApproved + miss.aiSuggestedApproved, minimum)}
            </Text>
            <Text size="xs" c="dimmed">
              of the approved mappings (manual or AI-suggested, current requirements), added by hand. A manual mapping
              counts as a miss even if the AI never had a chance to suggest it.
            </Text>
          </Group>
        )}
        <Text size="xs" c="dimmed" mt="xs">
          Audit precision and miss rate are a first look, not evaluation evidence; shown from {minimum} decisions
          (<Term page="aiRuns" term="Not enough decisions yet">otherwise "not enough decisions yet"</Term>), never filled with
          invented ones. From each suggestion's status now. A first look only: which suggestions were decided depends on the review
          order; the AI is evaluated on the random audit sample (<Anchor component={Link} to="/ai-evidence" size="xs">AI
          evidence</Anchor>). Which model is in use (champion) is kept by the AI service, not shown here.
        </Text>
      </Card>

      <Group justify="space-between" align="flex-end">
        <Title order={3}>Runs</Title>
        <Group>
          <Select label="Model" placeholder="Any model" clearable w={200} value={model ?? null} data={models}
            onChange={(value) => set("model", value)} comboboxProps={{ withinPortal: true }} />
          <Select label="Version" placeholder="Any version" clearable w={220} value={version ?? null} data={versions}
            onChange={(value) => set("version", value)} comboboxProps={{ withinPortal: true }} />
          <Select label="Sort" w={160} value={sort} allowDeselect={false} comboboxProps={{ withinPortal: true }}
            data={Object.entries(SORTS).map(([value, label]) => ({ value, label }))}
            onChange={(value) => value && set("sort", value)} />
        </Group>
      </Group>
      <ProblemAlert error={list.error} />
      {list.isPending && <Loader aria-label="Loading" />}
      {list.data && list.data.items.length === 0 && <Text c="dimmed">No runs match.</Text>}
      {list.data && list.data.items.length > 0 && (
        <Box style={{ overflowX: "auto" }}>
          <Table striped verticalSpacing="xs" aria-label="Runs">
            <Table.Thead>
              <Table.Tr>
                <Table.Th><HelpHeader page="aiRuns" term="Run" /></Table.Th>
                <Table.Th><HelpHeader page="aiRuns" term="Model version" /></Table.Th>
                <Table.Th ta="right"><HelpHeader page="aiRuns" term="Submitted" /></Table.Th>
                <Table.Th ta="right"><HelpHeader page="aiRuns" term="Created" /></Table.Th>
                <Table.Th ta="right"><HelpHeader page="aiRuns" term="Skipped" /></Table.Th>
                <Table.Th><HelpHeader page="aiRuns" term="Decisions so far" /></Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {list.data.items.map((run) => (
                <Table.Tr key={run.id}>
                  <Table.Td>
                    <Anchor component={Link} to={`/ai-runs/${run.id}`} size="sm">{formatDateTime(run.createdAt)}</Anchor>
                    <Text size="xs" c="dimmed">{run.createdBy?.name}</Text>
                  </Table.Td>
                  <Table.Td>
                    <Text span size="sm">{run.model} {run.modelVersion}</Text>
                    {run.synthetic && <Synthetic />}
                  </Table.Td>
                  <Table.Td ta="right">{run.counts?.submitted ?? 0}</Table.Td>
                  <Table.Td ta="right">{run.counts?.created ?? 0}</Table.Td>
                  <Table.Td ta="right">{run.counts?.skipped ?? 0}</Table.Td>
                  <Table.Td>
                    <Text size="xs">
                      {run.decided?.pending ?? 0} pending, {run.decided?.approved ?? 0} approved,{" "}
                      {run.decided?.rejected ?? 0} rejected
                    </Text>
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Box>
      )}
      {list.data && list.data.totalPages > 1 && (
        <Pagination total={list.data.totalPages} value={page} onChange={(next) => set("page", String(next))} />
      )}
    </Stack>
  );
}
