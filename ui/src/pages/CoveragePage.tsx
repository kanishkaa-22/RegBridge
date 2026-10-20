import { useState } from "react";
import { Alert, Anchor, Badge, Box, Group, List, Loader, Modal, Stack, Table, Text, TextInput, Title, Tooltip, UnstyledButton } from "@mantine/core";
import { IconAlertTriangle } from "@tabler/icons-react";
import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { $api, fetchClient } from "../api/client";
import { formatDate } from "../app/format";
import { ApplicabilityPanel } from "../applicability/ApplicabilityPanel";
import { ProblemAlert } from "../components/ProblemAlert";
import { buildMatrix, REASON_TEXT, STATUS_LOOK, STATUS_TERM, type Cell } from "../coverage/matrix";
import { GuideButton, HelpHeader, Term } from "../help/PageGuide";
import { coverageExample } from "../help/pageGuides";

/** Every cell, page by page (100 per request, the API's maximum). */
async function allCells(asOf: string | undefined): Promise<Cell[]> {
  const cells: Cell[] = [];
  for (let page = 0; ; page++) {
    const { data, error } = await fetchClient.GET("/api/coverage", {
      params: { query: { asOf, page, size: 100, sort: ["section,asc"] } },
    });
    if (error || !data) {
      throw error ?? new Error("no coverage data");
    }
    cells.push(...data.items);
    if (!data.hasNext) {
      return cells;
    }
  }
}

const HATCH = "repeating-linear-gradient(45deg, var(--mantine-color-gray-1), var(--mantine-color-gray-1) 4px, var(--mantine-color-gray-3) 4px, var(--mantine-color-gray-3) 8px)";

function CellBox({ cell, onOpen }: { cell: Cell | undefined; onOpen: (cell: Cell) => void }) {
  if (!cell) {
    return <Text size="xs" c="dimmed">-</Text>;
  }
  const look = STATUS_LOOK[(cell.status ?? "uncovered") as keyof typeof STATUS_LOOK];
  const notApplicable = cell.status === "not_applicable";
  const contradiction = notApplicable && cell.hasApprovedMappings;
  const label = `${cell.section}, ${cell.productCode}: ${look.label}${contradiction ? ", but approved mappings exist" : ""}`;
  return (
    <Tooltip label={label} withinPortal>
      <UnstyledButton
        aria-label={label}
        onClick={() => onOpen(cell)}
        w="100%"
        h={34}
        style={{
          borderRadius: 4,
          background: notApplicable ? HATCH : `var(--mantine-color-${look.color}-2)`,
          border: `1px solid var(--mantine-color-${look.color}-5)`,
          display: "flex",
          alignItems: "center",
          justifyContent: "center",
          gap: 4,
        }}
      >
        <Text size="xs" fw={500}>{notApplicable ? "n/a" : look.label}</Text>
        {contradiction && <IconAlertTriangle size={14} color="var(--mantine-color-orange-7)" />}
      </UnstyledButton>
    </Tooltip>
  );
}

function CellDetails({ cell }: { cell: Cell }) {
  const look = STATUS_LOOK[(cell.status ?? "uncovered") as keyof typeof STATUS_LOOK];
  return (
    <Stack gap="xs">
      <Text size="sm">{cell.regulationCitation}, {cell.section} for {cell.productCode}</Text>
      <Group gap="xs">
        <Term page="coverage" term={STATUS_TERM[(cell.status ?? "uncovered") as keyof typeof STATUS_TERM]} badge>
          <Badge color={look.color}>{look.label}</Badge>
        </Term>
        {cell.reason && <Text size="sm">{REASON_TEXT[cell.reason] ?? cell.reason}</Text>}
      </Group>
      {cell.status === "not_applicable" && (
        <Alert color="gray" title="Not applicable (confirmed)">
          {cell.applicabilityDecision?.reason}
          <Text size="xs" c="dimmed">
            {cell.applicabilityDecision?.decidedBy}, {formatDate(cell.applicabilityDecision?.decidedAt)}. If it applied, it
            would be: {STATUS_LOOK[(cell.statusIfApplicable ?? "uncovered") as keyof typeof STATUS_LOOK]?.label}
            {cell.reasonIfApplicable && ` (${REASON_TEXT[cell.reasonIfApplicable] ?? cell.reasonIfApplicable})`}.
          </Text>
          {cell.hasApprovedMappings && (
            <Text size="sm" c="orange.8" mt={4}>
              Approved mappings exist although it does not apply: one of the two decisions needs another look.
            </Text>
          )}
        </Alert>
      )}
      <Text size="sm">
        Mappings: {cell.approvedInForce} approved (in force), {cell.approvedOtherVersions} approved on other versions,{" "}
        {cell.pending} pending, {cell.rejected} rejected.
      </Text>
      {cell.coveringArtifacts.length > 0 && (
        <>
          <Text size="sm" fw={500}>Covered by</Text>
          <List size="sm">{cell.coveringArtifacts.map((artifact) => <List.Item key={artifact}>{artifact}</List.Item>)}</List>
        </>
      )}
      {cell.lastRejection && (
        <Text size="sm" c="dimmed">
          Last rejection: {cell.lastRejection.artifact}, {formatDate(cell.lastRejection.reviewedAt)}: "{cell.lastRejection.comment}"
        </Text>
      )}
      {cell.requirementId && cell.productId && (
        <>
          <Text size="sm" fw={500} mt="xs">Applicability of this pair</Text>
          {/* the matrix shows current wording only, so a proposal is always possible here */}
          <ApplicabilityPanel page="coverage" requirementId={cell.requirementId} productId={cell.productId} requirementCurrent />
          <Anchor component={Link} to={`/requirements/${cell.requirementId}`} size="sm">Open the requirement</Anchor>
        </>
      )}
    </Stack>
  );
}

/**
 * Coverage: one cell per current requirement x product, as of a date (default today in India). Covered = an
 * approved mapping to an artifact version in force; pending = only pending mappings; uncovered = neither (with the
 * reason); not applicable = a reviewer and a checker confirmed it doesn't apply (hatched; a warning when approved
 * mappings exist anyway). Click a cell for the details.
 */
export function CoveragePage() {
  const [params, setParams] = useSearchParams();
  const asOf = params.get("asOf") ?? undefined;
  const [open, setOpen] = useState<Cell | null>(null);
  const summary = $api.useQuery("get", "/api/coverage/summary", { params: { query: { asOf } } });
  const cells = useQuery({ queryKey: ["get", "/api/coverage", "all", asOf ?? ""], queryFn: () => allCells(asOf) });
  const matrix = cells.data ? buildMatrix(cells.data) : null;
  const totals = summary.data?.cells;

  return (
    <Stack>
      <Group justify="space-between" align="flex-end">
        <Group gap="sm" align="center">
          <Title order={2}>Coverage</Title>
          <GuideButton id="coverage" example={coverageExample(matrix?.rows[0] ? Object.values(matrix.rows[0].cells).find(Boolean) : undefined)} />
        </Group>
        <TextInput
          type="date"
          label="As of"
          value={asOf ?? summary.data?.asOf ?? ""}
          onChange={(event) => {
            const next = new URLSearchParams(params);
            if (event.currentTarget.value) {
              next.set("asOf", event.currentTarget.value);
            } else {
              next.delete("asOf");
            }
            setParams(next);
          }}
        />
      </Group>
      {totals && (
        <Group gap="xs">
          {/* the legend: each badge is a colour of the matrix */}
          <Term page="coverage" term="Covered" badge><Badge color="green" variant="light">{totals.covered} covered</Badge></Term>
          <Term page="coverage" term="Pending review" badge><Badge color="yellow" variant="light">{totals.pending} pending</Badge></Term>
          <Term page="coverage" term="Uncovered" badge><Badge color="red" variant="light">{totals.uncovered} uncovered</Badge></Term>
          <Term page="coverage" term="Not applicable (n/a)" badge>
            <Badge color="gray" variant="light">{totals.notApplicable} not applicable</Badge>
          </Term>
          <Text size="xs" c="dimmed">
            of <Term page="coverage" term="Summary badges">{totals.total} requirement x product cells</Term>
          </Text>
        </Group>
      )}
      {summary.data?.note && <Text size="xs" c="dimmed">{summary.data.note}</Text>}
      <ProblemAlert error={cells.error ?? summary.error} />
      {cells.isPending && <Loader aria-label="Loading" />}
      {matrix && (
        <Box style={{ overflowX: "auto" }}>
          <Table withTableBorder withColumnBorders aria-label="Coverage matrix" layout="fixed" miw={320 + matrix.products.length * 130}>
            <Table.Thead>
              <Table.Tr>
                <Table.Th w={320}><HelpHeader page="coverage" term="Requirement" /></Table.Th>
                {matrix.products.map((product) => (
                  <Table.Th key={product} ta="center">
                    <HelpHeader page="coverage" term="Product columns">{product}</HelpHeader>
                  </Table.Th>
                ))}
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {matrix.rows.map((row) => (
                <Table.Tr key={row.requirementId}>
                  <Table.Td>
                    <Text size="sm" fw={500}>{row.section}</Text>
                    <Text size="xs" c="dimmed"><Term page="coverage" term="Citation">{row.regulationCitation}</Term></Text>
                  </Table.Td>
                  {matrix.products.map((product) => (
                    <Table.Td key={product}><CellBox cell={row.cells[product]} onOpen={setOpen} /></Table.Td>
                  ))}
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Box>
      )}
      <Modal opened={open !== null} onClose={() => setOpen(null)} lockScroll={false} title="Coverage cell" size="lg">
        {open && <CellDetails cell={open} />}
      </Modal>
    </Stack>
  );
}
