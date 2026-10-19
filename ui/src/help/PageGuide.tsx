import { useState } from "react";
import { ActionIcon, Anchor, Badge, Card, Group, List, Stack, Text, Title, Tooltip, UnstyledButton } from "@mantine/core";
import { IconChevronDown, IconChevronRight, IconHelpCircle } from "@tabler/icons-react";
import { Link } from "react-router";
import { guideEntry, PAGE_GUIDES, type EntryKind, type GuideEntry, type GuideId } from "./pageGuides";

const STORAGE_PREFIX = "regbridge.guide.";

/** Whether the guide was left open; open on the first visit (nothing stored). Storage may be unavailable. */
export function readGuideOpen(id: GuideId): boolean {
  try {
    return window.localStorage.getItem(STORAGE_PREFIX + id) !== "closed";
  } catch {
    return true;
  }
}

export function storeGuideOpen(id: GuideId, open: boolean): void {
  try {
    window.localStorage.setItem(STORAGE_PREFIX + id, open ? "open" : "closed");
  } catch {
    // private mode or blocked storage: the card just opens again next time
  }
}

const KIND_LABEL: Record<EntryKind, string> = {
  section: "Parts of the page",
  column: "Columns",
  line: "Lines inside a cell",
  badge: "Badges",
  colour: "Colours",
  icon: "Icons",
  filter: "Filters and tabs",
  sort: "Sort options",
  field: "Fields",
  button: "Buttons",
  metric: "Metrics",
};
const KIND_ORDER = Object.keys(KIND_LABEL) as EntryKind[];

/**
 * "How to read this page": at the top of every page, collapsible, open on the first visit and remembered per page.
 * Text from pageGuides.ts; the example is built by the page from its first row.
 */
export function PageGuide({ id, example }: { id: GuideId; example: string }) {
  const [open, setOpen] = useState(() => readGuideOpen(id));
  const guide = PAGE_GUIDES[id];
  const entries = guide.entries as GuideEntry[];
  const toggle = () => {
    setOpen(!open);
    storeGuideOpen(id, !open);
  };
  return (
    <Card withBorder bg="blue.0" padding="sm" role="region" aria-label="How to read this page">
      <UnstyledButton onClick={toggle} aria-expanded={open} w="100%">
        <Group gap="xs">
          {open ? <IconChevronDown size={18} /> : <IconChevronRight size={18} />}
          <IconHelpCircle size={18} />
          <Text fw={600}>How to read this page</Text>
          {!open && <Text size="sm" c="dimmed">{guide.answers}</Text>}
        </Group>
      </UnstyledButton>
      {open && (
        <Stack gap="sm" mt="sm">
          <div>
            <Title order={5}>What this page answers</Title>
            <Text size="sm">{guide.answers}</Text>
          </div>
          <div>
            <Title order={5}>How to read it</Title>
            {KIND_ORDER.filter((kind) => entries.some((entry) => entry.kind === kind)).map((kind) => (
              <Stack key={kind} gap={2} mt={6}>
                <Text size="xs" c="dimmed" tt="uppercase">{KIND_LABEL[kind]}</Text>
                {entries.filter((entry) => entry.kind === kind).map((entry) => (
                  <Text key={entry.term} size="sm">
                    <Badge variant="outline" size="sm" mr={6} tt="none">{entry.term}</Badge>
                    {entry.text}
                  </Text>
                ))}
              </Stack>
            ))}
          </div>
          <div>
            <Title order={5}>Example</Title>
            <Text size="sm" fs="italic">{example}</Text>
          </div>
          <div>
            <Title order={5}>What to do here</Title>
            <List size="sm">{guide.todo.map((line) => <List.Item key={line}>{line}</List.Item>)}</List>
          </div>
          <Group gap="md">
            <Text size="sm" fw={600}>Related:</Text>
            {guide.related.map((link) => (
              <Anchor key={link.to} component={Link} to={link.to} size="sm">{link.label}</Anchor>
            ))}
          </Group>
        </Stack>
      )}
    </Card>
  );
}

/**
 * A column header with a small help icon whose tooltip shows the page guide's entry for it. A header without an entry
 * is marked (data-guide-missing), which guides.test.tsx turns into a failure.
 */
export function HelpHeader({ page, term, children }: { page: GuideId; term: string; children?: React.ReactNode }) {
  const entry = guideEntry(page, term);
  if (!entry) {
    return <span data-guide-missing={term}>{children ?? term}</span>;
  }
  return (
    <Group gap={4} wrap="nowrap" component="span" data-guide-entry={term} style={{ display: "inline-flex" }}>
      <span>{children ?? term}</span>
      <Tooltip label={entry.text} multiline w={340} withinPortal>
        <ActionIcon variant="subtle" size="xs" color="gray" aria-label={`What "${term}" means`}>
          <IconHelpCircle size={14} />
        </ActionIcon>
      </Tooltip>
    </Group>
  );
}
