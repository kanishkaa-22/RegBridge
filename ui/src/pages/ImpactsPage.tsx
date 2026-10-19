import { useState } from "react";
import { Anchor, Badge, Button, Card, Group, Loader, Pagination, SegmentedControl, Select, Stack, Text, Title } from "@mantine/core";
import { Link, useSearchParams } from "react-router";
import { $api } from "../api/client";
import { formatDate } from "../app/format";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { ProblemAlert } from "../components/ProblemAlert";
import { CarryForwardDialog, type ImpactItem } from "../impact/CarryForwardDialog";
import { WordDiff } from "../impact/WordDiff";
import { GuideButton, Term } from "../help/PageGuide";
import { impactsExample } from "../help/pageGuides";

const PAGE_SIZE = 20;

export const URGENCY = {
  overdue: { color: "red", label: "Overdue" },
  due_soon: { color: "orange", label: "Due soon" },
  upcoming: { color: "blue", label: "Upcoming" },
  no_end_date: { color: "gray", label: "No end date" },
} as const;
type Urgency = keyof typeof URGENCY;

const PROGRESS: Record<string, string> = {
  none: "Not started on the new version",
  pending: "Pending decision on the new version",
  approved: "Approved on the new version",
  rejected: "Rejected on the new version",
  not_applicable: "Not applicable on the new version",
};

const TYPES = { requirement_superseded: "New wording", artifact_new_version: "New artifact version" } as const;

/** When the change happens or happened, in words. */
export function whenText(days: number | null, date: string | null): string {
  if (days == null || date == null) {
    return "no end date";
  }
  if (days < 0) {
    return `${formatDate(date)} (${-days} days ago)`;
  }
  return days === 0 ? `${formatDate(date)} (today)` : `${formatDate(date)} (in ${days} days)`;
}

function ImpactCard({ item, onCarryForward, reviewer }: {
  item: ImpactItem;
  onCarryForward: (item: ImpactItem) => void;
  reviewer: boolean;
}) {
  const urgency = item.urgency ? URGENCY[item.urgency as Urgency] : null;
  const source = item.source;
  const target = item.target;
  const decision = item.newVersionDecision;
  return (
    <Card withBorder>
      <Group justify="space-between" align="flex-start">
        <Stack gap={2}>
          <Group gap="xs">
            {urgency && (
              <Term page="impacts" term={urgency.label} badge><Badge color={urgency.color}>{urgency.label}</Badge></Term>
            )}
            <Term page="impacts" term={item.type ? TYPES[item.type] : "New wording"} badge>
              <Badge variant="outline">{item.type ? TYPES[item.type] : "Change"}</Badge>
            </Term>
            {item.state === "resolved" && (
              <Term page="impacts" term="Resolved" badge><Badge color="green" variant="light">Resolved</Badge></Term>
            )}
            <Text size="sm" c="dimmed">
              <Term page="impacts" term="Header line">
                {item.product?.code} - {item.regulation?.citation} - change {whenText(item.daysUntilChange, item.changeDate)}
              </Term>
            </Text>
          </Group>
          <Text size="sm" mt={4}>
            <b>Decided on the old version:</b> {source?.requirement?.section}
            {source?.artifact && ` with ${source.artifact.code} v${source.artifact.version}`}
            {source?.kind === "applicability" ? " (not applicable)" : " (approved)"}
            {source?.decidedBy && ` by ${source.decidedBy}, ${formatDate(source.decidedAt)}`}
          </Text>
          <Text size="sm">
            <b>Newest version:</b> {target?.requirement?.section}
            {target?.artifact && ` with ${target.artifact.code} v${target.artifact.version}`}
            {target?.artifact?.effectiveDate && `, in force from ${formatDate(target.artifact.effectiveDate)}`}
          </Text>
          <Text size="sm" c="dimmed">
            {PROGRESS[item.progress ?? ""] ?? item.progress}
            {decision?.mappingId && (
              <> - <Anchor component={Link} to={`/mappings/${decision.mappingId}`} size="sm">open it</Anchor></>
            )}
          </Text>
        </Stack>
        {reviewer && item.carryForward && (
          <Button size="xs" onClick={() => onCarryForward(item)}>Carry forward</Button>
        )}
      </Group>
      {item.wording && (
        <Card withBorder mt="sm" bg="gray.0">
          <Text size="xs" c="dimmed" tt="uppercase" mb={4}>What the wording change did</Text>
          <WordDiff diff={item.wording.diff} />
        </Card>
      )}
    </Card>
  );
}

/**
 * Change impacts: approved mappings and not-applicable decisions made on wording that has been replaced, or on an
 * artifact version that has a newer one, need a look. Open first; each shows its urgency, what changed (word diff for
 * wording), how far the new version is, and carry forward when nothing exists on the new version yet.
 */
export function ImpactsPage() {
  const { user } = useAuth();
  const [params, setParams] = useSearchParams();
  const [carrying, setCarrying] = useState<ImpactItem | null>(null);
  const state = params.get("state") ?? "open";
  const urgency = params.get("urgency");
  const page = Math.max(1, Number(params.get("page") ?? "1") || 1);
  const summary = $api.useQuery("get", "/api/impacts/summary", {});
  const list = $api.useQuery("get", "/api/impacts", {
    params: {
      query: {
        state: state === "all" ? undefined : (state as "open" | "resolved"),
        urgency: (urgency ?? undefined) as Urgency | undefined,
        page: page - 1,
        size: PAGE_SIZE,
      },
    },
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
      <Group gap="sm" align="center">
        <Title order={2}>Change impacts</Title>
        <GuideButton id="impacts" example={impactsExample(list.data?.items[0])} />
      </Group>
      {summary.data && (
        <Text size="sm" c="dimmed">
          {summary.data.open} open, {summary.data.resolved} resolved; overdue {summary.data.openByUrgency?.overdue ?? 0},
          due soon {summary.data.openByUrgency?.due_soon ?? 0} (within {summary.data.dueSoonDays} days).
        </Text>
      )}
      <Group>
        <SegmentedControl
          value={state}
          onChange={(value) => set("state", value)}
          data={[{ value: "open", label: "Open" }, { value: "resolved", label: "Resolved" }, { value: "all", label: "All" }]}
        />
        <Select
          aria-label="Urgency"
          placeholder="Any urgency"
          clearable
          w={200}
          value={urgency}
          onChange={(value) => set("urgency", value)}
          data={Object.entries(URGENCY).map(([value, look]) => ({ value, label: look.label }))}
          comboboxProps={{ withinPortal: true }}
        />
      </Group>
      <ProblemAlert error={list.error ?? summary.error} />
      {list.isPending && <Loader aria-label="Loading" />}
      {list.data && list.data.items.length === 0 && <Text c="dimmed">Nothing here.</Text>}
      {list.data?.items.map((item) => (
        <ImpactCard key={item.id} item={item} reviewer={can(user?.role, "review")} onCarryForward={setCarrying} />
      ))}
      {list.data && list.data.totalPages > 1 && (
        <Pagination total={list.data.totalPages} value={page} onChange={(next) => set("page", String(next))} />
      )}
      <CarryForwardDialog item={carrying} onClose={() => setCarrying(null)} />
    </Stack>
  );
}
