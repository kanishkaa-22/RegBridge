import { Anchor, Badge, Box, Button, Group, Loader, Pagination, Select, Stack, Table, Text, Title } from "@mantine/core";
import { Link, useSearchParams } from "react-router";
import { $api } from "../api/client";
import { formatDateTime } from "../app/format";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { ProblemAlert } from "../components/ProblemAlert";
import { GuideButton, HelpHeader, Term } from "../help/PageGuide";
import { importsExample } from "../help/pageGuides";

const PAGE_SIZE = 20;
export const IMPORT_STATUS_COLOR: Record<string, string> = {
  pending: "yellow", confirmed: "green", rejected: "red", cancelled: "gray",
};
const STATUSES = ["pending", "confirmed", "rejected", "cancelled"] as const;
type Status = (typeof STATUSES)[number];

/** Regulation imports, newest first, filtered by status in the address; reviewers start a new one here. */
export function ImportsPage() {
  const { user } = useAuth();
  const [params, setParams] = useSearchParams();
  const status = (params.get("status") ?? undefined) as Status | undefined;
  const page = Math.max(1, Number(params.get("page") ?? "1") || 1);
  const list = $api.useQuery("get", "/api/imports", {
    params: { query: { status, page: page - 1, size: PAGE_SIZE, sort: ["createdAt,desc"] } },
  });
  const set = (name: string, value: string | null) => {
    const next = new URLSearchParams(params);
    if (value) {
      next.set(name, value);
    } else {
      next.delete(name);
    }
    if (name !== "page") {
      next.delete("page");
    }
    setParams(next);
  };

  return (
    <Stack>
      <Group justify="space-between" align="flex-end">
        <Group gap="sm" align="center">
          <Title order={2}>Regulation imports</Title>
          <GuideButton id="imports" example={importsExample(list.data?.items[0])} />
        </Group>
        <Group align="flex-end">
          <Select label="Status" placeholder="Any status" clearable w={180} value={status ?? null} data={[...STATUSES]}
            onChange={(value) => set("status", value)} comboboxProps={{ withinPortal: true }} />
          {can(user?.role, "review") && <Button component={Link} to="/imports/new">New import</Button>}
        </Group>
      </Group>
      <ProblemAlert error={list.error} />
      {list.isPending && <Loader aria-label="Loading" />}
      {list.data && list.data.items.length === 0 && <Text c="dimmed">No imports yet.</Text>}
      {list.data && list.data.items.length > 0 && (
        <Box style={{ overflowX: "auto" }}>
          <Table striped verticalSpacing="xs" aria-label="Imports">
            <Table.Thead>
              <Table.Tr>
                <Table.Th><HelpHeader page="imports" term="Import" /></Table.Th>
                <Table.Th><HelpHeader page="imports" term="Regulation" /></Table.Th>
                <Table.Th><HelpHeader page="imports" term="Status" /></Table.Th>
                <Table.Th><HelpHeader page="imports" term="Sections" /></Table.Th>
                <Table.Th><HelpHeader page="imports" term="Reviewed" /></Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {list.data.items.map((batch) => (
                <Table.Tr key={batch.id}>
                  <Table.Td>
                    <Anchor component={Link} to={`/imports/${batch.id}`} size="sm">{formatDateTime(batch.createdAt)}</Anchor>
                    <Text size="xs" c="dimmed">{batch.createdByName}</Text>
                    {batch.origin === "ai_suggested" && (
                      <Term page="imports" term="AI-proposed badge" badge>
                        <Badge size="xs" variant="outline" color="violet">AI-proposed</Badge>
                      </Term>
                    )}
                  </Table.Td>
                  <Table.Td><Text size="sm"><Term page="imports" term="Citation">{batch.citation}</Term></Text></Table.Td>
                  <Table.Td>
                    <Term page="imports" term="Status badge" badge>
                      <Badge size="sm" variant="light" color={IMPORT_STATUS_COLOR[batch.status ?? ""] ?? "gray"}>{batch.status}</Badge>
                    </Term>
                  </Table.Td>
                  <Table.Td>
                    <Text size="xs">
                      {batch.counts?.changed ?? 0} changed, {batch.counts?.new ?? 0} new, {batch.counts?.unchanged ?? 0} unchanged,{" "}
                      {batch.counts?.retire ?? 0} retired
                    </Text>
                  </Table.Td>
                  <Table.Td>
                    <Text size="xs">{batch.reviewerName ? `${batch.reviewerName}, ${formatDateTime(batch.reviewedAt)}` : "-"}</Text>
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
