import { useState } from "react";
import { Anchor, Badge, Box, Group, Loader, Pagination, Table, Text } from "@mantine/core";
import { Link } from "react-router";
import { $api } from "../api/client";
import { formatDate } from "../app/format";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { ProblemAlert } from "../components/ProblemAlert";
import { ReasonButton } from "../components/ReasonButton";
import { HelpHeader, Term } from "../help/PageGuide";
import { reviewBlocked, ReviewDialog, type Decision } from "./ApplicabilityPanel";

export const PAGE_SIZE = 20;

/**
 * The review queue's "Pending applicability proposals" tab: every pending record (a not-applicable proposal or a
 * withdrawal), oldest first, so a second reviewer can find and decide it. Each links to its requirement, where the
 * record is marked. No filters (the full applicability list is an open item).
 */
export function PendingApplicability({ page, onPage }: { page: number; onPage: (page: number) => void }) {
  const { user } = useAuth();
  const reviewer = can(user?.role, "review");
  const list = $api.useQuery("get", "/api/applicability", {
    params: { query: { status: "pending", page: page - 1, size: PAGE_SIZE, sort: ["createdAt,asc"] } },
  });
  const [deciding, setDeciding] = useState<{ decision: Decision; verdict: "confirm" | "reject" } | null>(null);

  if (list.error) {
    return <ProblemAlert error={list.error} />;
  }
  if (!list.data) {
    return <Loader aria-label="Loading" />;
  }
  if (list.data.items.length === 0) {
    return <Text c="dimmed">No applicability proposals wait for a decision.</Text>;
  }
  return (
    <>
      <Box style={{ overflowX: "auto" }}>
        <Table striped verticalSpacing="sm" aria-label="Pending applicability proposals">
          <Table.Thead>
            <Table.Tr>
              <Table.Th><HelpHeader page="queue" term="Proposal" /></Table.Th>
              <Table.Th><HelpHeader page="queue" term="Requirement" /></Table.Th>
              <Table.Th><HelpHeader page="queue" term="Product" /></Table.Th>
              <Table.Th><HelpHeader page="queue" term="Reason" /></Table.Th>
              <Table.Th><HelpHeader page="queue" term="Proposed" /></Table.Th>
              <Table.Th><HelpHeader page="queue" term="Action" /></Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {list.data.items.map((decision) => {
              const blocked = reviewBlocked(decision, user);
              return (
                <Table.Tr key={decision.id}>
                  <Table.Td>
                    <Term page="queue" term="Proposal badge" badge>
                      <Badge size="sm" variant="light" color={decision.kind === "withdrawal" ? "orange" : "gray"}>
                        {decision.kind === "withdrawal" ? "withdrawal" : "not applicable"}
                      </Badge>
                    </Term>
                  </Table.Td>
                  <Table.Td>
                    <Anchor component={Link} size="sm" fw={600}
                      to={`/requirements/${decision.requirement?.id}?decision=${decision.id}`}>
                      {decision.requirement?.section}
                    </Anchor>
                    <Text size="xs" c="dimmed">
                      <Term page="queue" term="Citation line">{decision.requirement?.citation}</Term>
                    </Text>
                  </Table.Td>
                  <Table.Td><Text size="sm">{decision.product?.code}</Text></Table.Td>
                  <Table.Td maw={360}><Text size="sm">{decision.reason}</Text></Table.Td>
                  <Table.Td>
                    <Text size="xs">{decision.createdBy?.name}</Text>
                    <Text size="xs" c="dimmed">{formatDate(decision.createdAt)}</Text>
                  </Table.Td>
                  <Table.Td>
                    {reviewer ? (
                      <Group gap={6} wrap="nowrap">
                        <ReasonButton size="xs" color="green" reason={blocked}
                          onClick={() => setDeciding({ decision, verdict: "confirm" })}>
                          Confirm
                        </ReasonButton>
                        <ReasonButton size="xs" color="red" variant="light" reason={blocked}
                          onClick={() => setDeciding({ decision, verdict: "reject" })}>
                          Reject
                        </ReasonButton>
                      </Group>
                    ) : (
                      <Text size="xs" c="dimmed">Pending</Text>
                    )}
                    {blocked && reviewer && <Text size="xs" c="dimmed" mt={4}>Proposed by you</Text>}
                  </Table.Td>
                </Table.Tr>
              );
            })}
          </Table.Tbody>
        </Table>
      </Box>
      {list.data.totalPages > 1 && <Pagination total={list.data.totalPages} value={page} onChange={onPage} />}
      <ReviewDialog decision={deciding?.decision ?? null} verdict={deciding?.verdict ?? "confirm"}
        onClose={() => setDeciding(null)} />
    </>
  );
}
