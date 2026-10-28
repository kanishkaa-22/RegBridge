import { useState } from "react";
import {
  Alert, Anchor, Badge, Group, Loader, Pagination, Select, Stack, Table, Tabs, Text, Title,
} from "@mantine/core";
import { Link, useSearchParams } from "react-router";
import { $api } from "../api/client";
import { formatDateTime } from "../app/format";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { PendingApplicability } from "../applicability/PendingApplicability";
import { ProblemAlert } from "../components/ProblemAlert";
import { ReasonButton } from "../components/ReasonButton";
import { decisionBlock, type MappingItem } from "../mapping/decision";
import { DecisionDialog, type Decision } from "../mapping/DecisionDialog";
import { FlagBadges } from "../mapping/flags";
import { GuideButton, HelpHeader, Term } from "../help/PageGuide";
import { queueExample } from "../help/pageGuides";
import { ContextBlock } from "../components/ContextBlock";

export const PAGE_SIZE = 20;

/** The four views of the queue; the audit sample comes first (the AI's evaluation depends on it being decided). */
const VIEWS = {
  audit: { label: "Audit sample", status: "pending", flag: "audit" },
  pending: { label: "All pending", status: "pending", flag: undefined },
  approved: { label: "Approved", status: "approved", flag: undefined },
  rejected: { label: "Rejected", status: "rejected", flag: undefined },
} as const;
type View = keyof typeof VIEWS;
/** The tabs: the four mapping views, then the pending applicability proposals (a second reviewer decides them). */
type Tab = View | "applicability";
const APPLICABILITY_LABEL = "Pending applicability proposals";

const SORTS = {
  "createdAt,asc": "Oldest first",
  "uncertainty,desc": "Most uncertain first",
  "confidence,desc": "Highest confidence first",
  "reviewedAt,desc": "Decided most recently",
} as const;
type SortKey = keyof typeof SORTS;

/** How many mappings each view holds (one small request per view: size 1, only totalItems is used). */
function useViewCounts(): Partial<Record<Tab, number>> & { failed: boolean } {
  const useCount = (view: View) => {
    const { status, flag } = VIEWS[view];
    return $api.useQuery("get", "/api/mappings", { params: { query: { status, flag, page: 0, size: 1 } } });
  };
  const audit = useCount("audit");
  const pending = useCount("pending");
  const approved = useCount("approved");
  const rejected = useCount("rejected");
  const applicability = $api.useQuery("get", "/api/applicability", {
    params: { query: { status: "pending", page: 0, size: 1 } },
  });
  return {
    applicability: applicability.data?.totalItems,
    audit: audit.data?.totalItems,
    pending: pending.data?.totalItems,
    approved: approved.data?.totalItems,
    rejected: rejected.data?.totalItems,
    failed: audit.isError,
  };
}

const excerpt = (text: string | null | undefined, length = 140) =>
  !text ? "" : text.length <= length ? text : text.slice(0, length).trimEnd() + "...";

function Confidence({ value }: { value: number | null }) {
  // a model probability, not a share of counted decisions (so no "x of y")
  return value == null ? <Text size="sm" c="dimmed">-</Text>
    : <Text size="sm"><Term page="queue" term="Confidence">{Math.round(value * 100)}%</Term></Text>;
}

/**
 * The review queue: audit sample first, then everything pending (sortable, e.g. most uncertain first), and the
 * decided ones. Approve / reject right in the list; the row opens the mapping's detail. View, page and sort are in
 * the address, so a link or the back button returns to the same place.
 */
export function QueuePage() {
  const { user } = useAuth();
  const [params, setParams] = useSearchParams();
  const counts = useViewCounts();
  const asked = params.get("view") as Tab | null;
  // no view in the address: the audit sample if it has items (it must be decided first), else everything pending
  const tab: Tab = asked && (asked in VIEWS || asked === "applicability") ? asked
    : (counts.audit ?? 0) > 0 ? "audit" : "pending";
  const onApplicability = tab === "applicability";
  const view: View = onApplicability ? "pending" : (tab as View);
  const sort: SortKey = (params.get("sort") as SortKey) in SORTS ? (params.get("sort") as SortKey)
    : view === "approved" || view === "rejected" ? "reviewedAt,desc" : "createdAt,asc";
  const page = Math.max(1, Number(params.get("page") ?? "1") || 1);
  const [deciding, setDeciding] = useState<{ mapping: MappingItem; decision: Decision } | null>(null);

  const selected = VIEWS[view];
  const list = $api.useQuery("get", "/api/mappings", {
    params: {
      query: { status: selected.status, flag: selected.flag, page: page - 1, size: PAGE_SIZE, sort: [sort] },
    },
  }, { enabled: !onApplicability });

  const go = (next: { view?: Tab; sort?: SortKey; page?: number }) => {
    const merged = new URLSearchParams(params);
    if (next.view) {
      merged.set("view", next.view);
      merged.delete("sort");
      merged.delete("page");
    }
    if (next.sort) {
      merged.set("sort", next.sort);
      merged.delete("page");
    }
    if (next.page) {
      merged.set("page", String(next.page));
    }
    setParams(merged);
  };

  const decided = selected.status !== "pending";
  if (!asked && counts.audit === undefined && !counts.failed) {
    return <Loader aria-label="Loading" />;
  }
  const reviewer = can(user?.role, "review");

  return (
    <Stack>
      <Group justify="space-between" align="flex-end">
        <Group gap="sm" align="center">
          <Title order={2}>Review queue</Title>
          <GuideButton id="queue" example={queueExample(list.data?.items[0])} />
        </Group>
        {!onApplicability && <Select
          aria-label="Sort"
          w={240}
          data={Object.entries(SORTS)
            .filter(([key]) => (decided ? true : key !== "reviewedAt,desc"))
            .map(([value, label]) => ({ value, label }))}
          value={sort}
          onChange={(value) => value && go({ sort: value as SortKey })}
          allowDeselect={false}
          comboboxProps={{ withinPortal: true }}
        />}
      </Group>
      {tab === "audit" && (
        <Alert color="blue" variant="light">
          Decide these first: they are a random sample the AI is evaluated on, so they must all be decided, whatever
          they look like.
        </Alert>
      )}
      <Tabs value={tab} onChange={(value) => value && go({ view: value as Tab })}>
        <Tabs.List>
          {(Object.keys(VIEWS) as View[]).map((key) => (
            <Tabs.Tab key={key} value={key}>
              {VIEWS[key].label}
              {counts[key] !== undefined && (
                // a tab is already a button, so no popover inside it; the drawer defines the counts
                <Badge ml={6} size="sm" color={key === "audit" && counts[key] > 0 ? "blue" : "gray"}
                  data-guide-entry="Counts on the tabs" aria-label={`${counts[key]} ${VIEWS[key].label.toLowerCase()}`}>
                  {counts[key]}
                </Badge>
              )}
            </Tabs.Tab>
          ))}
          <Tabs.Tab value="applicability">
            {APPLICABILITY_LABEL}
            {counts.applicability !== undefined && (
              <Badge ml={6} size="sm" color={counts.applicability > 0 ? "yellow" : "gray"}
                data-guide-entry="Counts on the tabs" aria-label={`${counts.applicability} pending applicability proposals`}>
                {counts.applicability}
              </Badge>
            )}
          </Tabs.Tab>
        </Tabs.List>
      </Tabs>

      {onApplicability && <PendingApplicability page={page} onPage={(next) => go({ page: next })} />}
      {!onApplicability && <>
      <ProblemAlert error={list.error} />
      {list.isPending && <Loader aria-label="Loading" />}
      {list.data && list.data.items.length === 0 && (
        <Text c="dimmed">{view === "audit" ? "No audit items waiting." : "Nothing here."}</Text>
      )}
      {list.data && list.data.items.length > 0 && (
        <Table striped highlightOnHover verticalSpacing="sm" aria-label="Mappings">
          <Table.Thead>
            <Table.Tr>
              <Table.Th><HelpHeader page="queue" term="Requirement" /></Table.Th>
              <Table.Th><HelpHeader page="queue" term="Artifact" /></Table.Th>
              <Table.Th><HelpHeader page="queue" term="AI" /></Table.Th>
              <Table.Th><HelpHeader page="queue" term="Flags" /></Table.Th>
              <Table.Th><HelpHeader page="queue" term={decided ? "Decision" : "Action"} /></Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {list.data.items.map((item) => {
              const block = decisionBlock(user, item);
              return (
                <Table.Tr key={item.id}>
                  <Table.Td maw={420}>
                    <Anchor component={Link} to={`/mappings/${item.id}`} fw={600} size="sm">
                      {item.requirement?.section}
                    </Anchor>
                    <Text size="xs" c="dimmed">
                      <Term page="queue" term="Citation line">{item.requirement?.regulationCitation}</Term>
                    </Text>
                    <ContextBlock context={item.requirement?.context ?? []} page="queue" compact />
                    <Text size="sm">{excerpt(item.requirement?.verbatimText)}</Text>
                  </Table.Td>
                  <Table.Td>
                    <Text size="sm" fw={500}>
                      {item.artifact?.code} v{item.artifact?.version}
                    </Text>
                    <Text size="xs" c="dimmed">
                      {item.artifact?.productCode} - {item.artifact?.type}
                    </Text>
                    <Text size="xs">{item.artifact?.title}</Text>
                  </Table.Td>
                  <Table.Td>
                    {item.origin === "ai_suggested" ? (
                      <>
                        <Confidence value={item.confidence} />
                        <Text size="xs" c="dimmed">
                          <Term page="queue" term="Model version">{item.suggestion?.modelVersion}</Term>
                        </Text>
                      </>
                    ) : (
                      <Text size="xs" c="dimmed">{(item.origin ?? "unknown").replace("_", " ")} by {item.createdByName ?? "-"}</Text>
                    )}
                  </Table.Td>
                  <Table.Td maw={220}>
                    <FlagBadges flags={item.flags} page="queue" />
                  </Table.Td>
                  <Table.Td>
                    {decided ? (
                      <>
                        <Term page="queue" term="Decision badge" badge>
                          <Badge color={item.status === "approved" ? "green" : "red"} variant="light">{item.status}</Badge>
                        </Term>
                        <Text size="xs">{item.reviewerName}</Text>
                        <Text size="xs" c="dimmed">{formatDateTime(item.reviewedAt)}</Text>
                      </>
                    ) : reviewer && (block.allowed || block.showButtons) ? (
                      <Group gap={6} wrap="nowrap">
                        <ReasonButton size="xs" color="green" reason={block.allowed ? null : block.reason}
                          onClick={() => setDeciding({ mapping: item, decision: "approve" })}>
                          Approve
                        </ReasonButton>
                        <ReasonButton size="xs" color="red" variant="light" reason={block.allowed ? null : block.reason}
                          onClick={() => setDeciding({ mapping: item, decision: "reject" })}>
                          Reject
                        </ReasonButton>
                      </Group>
                    ) : (
                      <Text size="xs" c="dimmed">Pending</Text>
                    )}
                    {!block.allowed && block.showButtons && (
                      <Text size="xs" c="dimmed" mt={4}>Created by you</Text>
                    )}
                  </Table.Td>
                </Table.Tr>
              );
            })}
          </Table.Tbody>
        </Table>
      )}
      {list.data && list.data.totalPages > 1 && (
        <Pagination total={list.data.totalPages} value={page} onChange={(next) => go({ page: next })} />
      )}
      </>}
      {deciding && (
        <DecisionDialog mapping={deciding.mapping} decision={deciding.decision} onClose={() => setDeciding(null)} />
      )}
    </Stack>
  );
}
