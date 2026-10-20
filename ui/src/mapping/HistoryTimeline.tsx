import { Code, Text, Timeline } from "@mantine/core";
import type { components } from "../api/schema";
import { formatDateTime } from "../app/format";

type Change = components["schemas"]["AuditChange"];

/** One audit event as every history endpoint sends it (mappings, users, ...). */
export interface HistoryEvent {
  auditId: number;
  action: string | null;
  at: string | null;
  actor: { name: string | null } | null;
  summary: string | null;
  changes: Change[] | null;
}

/** A stored value as people read it: text as is, nothing as "-", anything else as JSON. */
function show(value: unknown): string {
  if (value === null || value === undefined) {
    return "-";
  }
  return typeof value === "string" ? value : JSON.stringify(value);
}

/** The changed fields of an audit event, one line each: "status: pending -> rejected". */
export function describeChanges(changes: readonly Change[] | null): string[] {
  return (changes ?? []).map((change) => `${change.field}: ${show(change.old)} -> ${show(change.new)}`);
}

/**
 * Who did what and when, oldest first, straight from the audit log (written by database triggers, so it can't be
 * skipped). Values inside the changes are shown as stored (they may carry the database's +05:30 offset).
 */
export function HistoryTimeline({ events, noActor = "system" }: {
  events: readonly HistoryEvent[];
  /** What to say when no actor was recorded (e.g. "at a login" for a user's failed logins). */
  noActor?: string;
}) {
  if (events.length === 0) {
    return <Text c="dimmed">No history recorded.</Text>;
  }
  return (
    <Timeline active={events.length - 1} bulletSize={14} lineWidth={2}>
      {events.map((event) => (
        <Timeline.Item key={event.auditId} title={event.summary ?? event.action ?? "Change"}>
          <Text size="xs" c="dimmed">
            {formatDateTime(event.at)}
            {event.actor?.name ? ` - ${event.actor.name}` : ` - ${noActor}`}
          </Text>
          {/* a creation lists every field as new; its summary already says what was created */}
          {event.action !== "INSERT" && describeChanges(event.changes).map((line) => (
            <Code key={line} block={false} fz="xs" mr={4}>
              {line}
            </Code>
          ))}
        </Timeline.Item>
      ))}
    </Timeline>
  );
}
