import { useState, type FormEvent } from "react";
import { Anchor, Badge, Box, Button, Group, Loader, Pagination, Select, Stack, Switch, Table, Text, TextInput, Title } from "@mantine/core";
import { Link, useSearchParams } from "react-router";
import { $api } from "../api/client";
import { formatDate } from "../app/format";
import { ProblemAlert } from "../components/ProblemAlert";
import { GuideButton, HelpHeader, Term } from "../help/PageGuide";
import { requirementsExample } from "../help/pageGuides";
import { ContextBlock } from "../components/ContextBlock";

const PAGE_SIZE = 20;
const excerpt = (text: string | null | undefined, length = 180) =>
  !text ? "" : text.length <= length ? text : text.slice(0, length).trimEnd() + "...";

/**
 * Requirements: browse every requirement (current wording by default), filtered by regulation, or search their
 * verbatim text (ranked by relevance on the server). Search, filters and page live in the address.
 */
export function RequirementsPage() {
  const [params, setParams] = useSearchParams();
  const q = params.get("q") ?? "";
  const regulationId = params.get("regulation") ?? undefined;
  const all = params.get("all") === "true";
  const page = Math.max(1, Number(params.get("page") ?? "1") || 1);
  const [typed, setTyped] = useState(q);
  const regulations = $api.useQuery("get", "/api/regulations", { params: { query: { page: 0, size: 100, sort: ["citation,asc"] } } });
  const list = $api.useQuery("get", "/api/requirements", {
    params: {
      query: {
        q: q || undefined, regulationId, current: !all, page: page - 1, size: PAGE_SIZE,
        sort: [q ? "rank,desc" : "citation,asc", ...(q ? [] : ["section,asc"])],
      },
    },
  });
  const set = (changes: Record<string, string | null>) => {
    const next = new URLSearchParams(params);
    for (const [name, value] of Object.entries(changes)) {
      if (value) {
        next.set(name, value);
      } else {
        next.delete(name);
      }
    }
    if (!("page" in changes)) {
      next.delete("page");
    }
    setParams(next);
  };
  const search = (event: FormEvent) => {
    event.preventDefault();
    set({ q: typed.trim() || null });
  };

  return (
    <Stack>
      <Group gap="sm" align="center">
        <Title order={2}>Requirements</Title>
        <GuideButton id="requirements" example={requirementsExample(list.data?.items[0], q)} />
      </Group>
      <Group align="flex-end" justify="space-between">
        <form onSubmit={search}>
          <Group align="flex-end" gap="xs">
            <TextInput label="Search the verbatim text" placeholder="e.g. grievance days" w={320} value={typed}
              onChange={(event) => setTyped(event.currentTarget.value)} />
            <Button type="submit" variant="light">Search</Button>
            {q && <Button variant="subtle" color="gray" onClick={() => { setTyped(""); set({ q: null }); }}>Clear</Button>}
          </Group>
        </form>
        <Group align="flex-end">
          <Select label="Regulation" placeholder="Any regulation" clearable w={260} value={regulationId ?? null}
            data={(regulations.data?.items ?? []).map((r) => ({ value: r.id, label: r.citation ?? r.id }))}
            onChange={(value) => set({ regulation: value })} comboboxProps={{ withinPortal: true }} />
          <Switch label="Include superseded wording" checked={all} mb={8}
            onChange={(event) => set({ all: event.currentTarget.checked ? "true" : null })} />
        </Group>
      </Group>

      <ProblemAlert error={list.error ?? regulations.error} />
      {list.isPending && <Loader aria-label="Loading" />}
      {list.data && list.data.items.length === 0 && <Text c="dimmed">{q ? `No requirement mentions "${q}".` : "Nothing here."}</Text>}
      {list.data && list.data.items.length > 0 && (
        <Box style={{ overflowX: "auto" }}>
          <Table striped verticalSpacing="xs" aria-label="Requirements">
            <Table.Thead>
              <Table.Tr>
                <Table.Th><HelpHeader page="requirements" term="Section" /></Table.Th>
                <Table.Th><HelpHeader page="requirements" term="Regulation" /></Table.Th>
                <Table.Th><HelpHeader page="requirements" term="Verbatim text" /></Table.Th>
                <Table.Th><HelpHeader page="requirements" term="Retrieved" /></Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {list.data.items.map((item) => (
                <Table.Tr key={item.id}>
                  <Table.Td>
                    <Anchor component={Link} to={`/requirements/${item.id}`} size="sm" fw={600}>{item.section}</Anchor>
                    {!item.current && (
                      <Term page="requirements" term="Superseded badge" badge>
                        <Badge ml={6} size="xs" color="orange" variant="light">superseded</Badge>
                      </Term>
                    )}
                  </Table.Td>
                  <Table.Td><Text size="xs"><Term page="requirements" term="Citation">{item.regulationCitation}</Term></Text></Table.Td>
                  <Table.Td maw={560}>
                    <ContextBlock context={item.context} page="requirements" compact />
                    <Text size="sm">{excerpt(item.verbatimText)}</Text>
                  </Table.Td>
                  <Table.Td><Text size="xs">{formatDate(item.retrievalDate)}</Text></Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Box>
      )}
      {list.data && list.data.totalPages > 1 && (
        <Pagination total={list.data.totalPages} value={page} onChange={(next) => set({ page: String(next) })} />
      )}
    </Stack>
  );
}
