import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import {
  ActionIcon, Alert, Anchor, Badge, Box, Button, Drawer, Group, List, Popover, Stack, Text, Title, UnstyledButton,
} from "@mantine/core";
import { IconInfoCircle } from "@tabler/icons-react";
import { Link } from "react-router";
import { guideEntry, PAGE_GUIDES, type EntryKind, type GuideEntry, type GuideId } from "./pageGuides";

/** Hover popovers open and close after this pause, so moving the mouse across a table doesn't make them flicker. */
export const HOVER_DELAY_MS = 300;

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

// ---------------- the drawer, opened from the page's button or a term's "More..." ----------------

interface GuideApi {
  /** Opens the drawer with the page's guide, scrolled to the term's entry if given. */
  openGuide: (page: GuideId, term?: string) => void;
  /** The page's worked example (built from its first row), shown in the drawer. */
  setExample: (page: GuideId, example: string) => void;
}

const GuideContext = createContext<GuideApi | null>(null);

/** Gives the page's terms and its button the drawer; holds the drawer itself (closed until someone opens it). */
export function GuideProvider({ children }: { children: React.ReactNode }) {
  const [shown, setShown] = useState<{ page: GuideId; term?: string } | null>(null);
  const [examples, setExamples] = useState<Partial<Record<GuideId, string>>>({});
  const api = useMemo<GuideApi>(() => ({
    openGuide: (page, term) => setShown({ page, term }),
    setExample: (page, example) => setExamples((all) => (all[page] === example ? all : { ...all, [page]: example })),
  }), []);
  return (
    <GuideContext.Provider value={api}>
      {children}
      <Drawer
        opened={shown !== null}
        onClose={() => setShown(null)}
        position="right"
        size="lg"
        lockScroll={false}
        title={<Text fw={600}>How to read this page{shown ? `: ${PAGE_GUIDES[shown.page].title}` : ""}</Text>}
      >
        {shown && (
          <GuideContent
            page={shown.page}
            focus={shown.term}
            example={examples[shown.page] ?? PAGE_GUIDES[shown.page].fallbackExample}
            onNavigate={() => setShown(null)}
          />
        )}
      </Drawer>
    </GuideContext.Provider>
  );
}

export const entryAnchor = (term: string) =>
  "guide-entry-" + Array.from(term.toLowerCase()).map((c) => (c >= "a" && c <= "z") || (c >= "0" && c <= "9") ? c : "-").join("");

/** The full guide of a page: what it answers, every entry by kind, the worked example, what to do, related pages. */
function GuideContent({ page, focus, example, onNavigate }: {
  page: GuideId;
  focus?: string;
  example: string;
  onNavigate: () => void;
}) {
  const guide = PAGE_GUIDES[page];
  const entries = guide.entries as GuideEntry[];
  useEffect(() => {
    if (!focus) {
      return;
    }
    // after the drawer has placed its own focus: show the entry and move the keyboard there
    const frame = window.requestAnimationFrame(() => {
      const element = document.getElementById(entryAnchor(focus));
      element?.scrollIntoView({ block: "center" });
      element?.focus();
    });
    return () => window.cancelAnimationFrame(frame);
  }, [focus]);
  return (
    <Stack gap="sm">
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
              <Box
                key={entry.term}
                id={entryAnchor(entry.term)}
                tabIndex={-1}
                data-focused={entry.term === focus || undefined}
                p={4}
                bg={entry.term === focus ? "yellow.1" : undefined}
                style={{ borderRadius: 4 }}
              >
                <Text size="sm">
                  <Badge variant="outline" size="sm" mr={6} tt="none">{entry.term}</Badge>
                  {entry.text}
                </Text>
              </Box>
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
          <Anchor key={link.to} component={Link} to={link.to} size="sm" onClick={onNavigate}>{link.label}</Anchor>
        ))}
      </Group>
    </Stack>
  );
}

/** The page header's small "How to read this page" button; it also hands the page's worked example to the drawer. */
export function GuideButton({ id, example }: { id: GuideId; example: string }) {
  const api = useContext(GuideContext);
  useEffect(() => {
    api?.setExample(id, example);
  }, [api, id, example]);
  return (
    <Button variant="subtle" size="compact-sm" leftSection={<IconInfoCircle size={16} />} data-guide-button={id}
      onClick={() => api?.openGuide(id)}>
      How to read this page
    </Button>
  );
}

// ---------------- short definitions on the page ----------------

/**
 * Open / close with the hover pause for a mouse; at once on keyboard focus and on a tap or click. Enter (or space)
 * on the term opens the drawer at its entry, so keyboard users reach the full text too.
 */
function useTermPopover(openDrawer: () => void) {
  const [opened, setOpened] = useState(false);
  const timer = useRef<number | undefined>(undefined);
  // the drawer gives the focus back to the term when it closes: that focus must not open the definition again
  const drawerOpened = useRef(false);
  const dropdown = useRef<HTMLDivElement>(null);
  const more = () => {
    set(false);
    drawerOpened.current = true;
    openDrawer();
  };
  const set = useCallback((next: boolean, delay = 0) => {
    window.clearTimeout(timer.current);
    if (delay === 0) {
      setOpened(next);
    } else {
      timer.current = window.setTimeout(() => setOpened(next), delay);
    }
  }, []);
  useEffect(() => () => window.clearTimeout(timer.current), []);
  const target = {
    onPointerEnter: (event: React.PointerEvent) => event.pointerType === "mouse" && set(true, HOVER_DELAY_MS),
    onPointerLeave: (event: React.PointerEvent) => event.pointerType === "mouse" && set(false, HOVER_DELAY_MS),
    onFocus: () => {
      if (drawerOpened.current) {
        drawerOpened.current = false;
        return;
      }
      set(true);
    },
    onBlur: (event: React.FocusEvent) => {
      if (!dropdown.current?.contains(event.relatedTarget as Node | null)) {
        set(false);
      }
    },
    // a tap (touch screens have no hover) or a click: open, and stay open until a tap elsewhere or Escape
    onClick: (event: React.MouseEvent) => {
      event.preventDefault();
      set(true);
    },
    onKeyDown: (event: React.KeyboardEvent) => {
      if (event.key === "Enter" || event.key === " ") {
        event.preventDefault();
        more();
      } else if (event.key === "Escape") {
        set(false);
      }
    },
  };
  const dropdownProps = {
    ref: dropdown,
    onPointerEnter: (event: React.PointerEvent) => event.pointerType === "mouse" && set(true),
    onPointerLeave: (event: React.PointerEvent) => event.pointerType === "mouse" && set(false, HOVER_DELAY_MS),
    // keeps the focus on the term while "More..." is clicked
    onMouseDown: (event: React.MouseEvent) => event.preventDefault(),
  };
  return { opened, setOpened: set, target, dropdownProps, more };
}

function TermPopover({ page, entry, detail, children }: {
  page: GuideId;
  entry: GuideEntry;
  detail?: string;
  children: (target: ReturnType<typeof useTermPopover>["target"] & { "aria-expanded": boolean }) => React.ReactElement;
}) {
  const api = useContext(GuideContext);
  const popover = useTermPopover(() => api?.openGuide(page, entry.term));
  return (
    <Popover
      opened={popover.opened}
      onChange={(next) => popover.setOpened(next)}
      onDismiss={() => popover.setOpened(false)}
      width={320}
      position="top"
      withArrow
      shadow="md"
      withinPortal
      trapFocus={false}
      returnFocus={false}
    >
      <Popover.Target>{children({ ...popover.target, "aria-expanded": popover.opened })}</Popover.Target>
      <Popover.Dropdown {...popover.dropdownProps} p="xs" data-term-popover={entry.term}>
        <Text size="sm">{entry.short}</Text>
        {detail && <Text size="xs" c="dimmed" mt={4} style={{ wordBreak: "break-word" }}>{detail}</Text>}
        {api && (
          <UnstyledButton
            mt={6}
            fz="xs"
            c="blue.7"
            td="underline"
            onClick={popover.more}
          >
            More…
          </UnstyledButton>
        )}
      </Popover.Dropdown>
    </Popover>
  );
}

/**
 * A defined term on the page (a badge, a line, a metric label, a model version, a citation): marked with a dotted
 * underline; its short definition opens on hover, focus or tap, with "More..." to the drawer's entry. Without an entry
 * it is marked data-guide-missing, which guides.test.tsx turns into a failure.
 */
export function Term({ page, term, detail, badge = false, children }: {
  page: GuideId;
  term: string;
  /** Extra text under the definition, e.g. a flag's full wording. */
  detail?: string;
  /** Children are a badge: underline the whole badge rather than text. */
  badge?: boolean;
  children: React.ReactNode;
}) {
  const entry = guideEntry(page, term);
  if (!entry) {
    return <span data-guide-missing={term}>{children}</span>;
  }
  return (
    <TermPopover page={page} entry={entry} detail={detail}>
      {(target) => (
        <span
          {...target}
          role="button"
          tabIndex={0}
          aria-haspopup="dialog"
          data-guide-entry={term}
          style={badge
            ? { display: "inline-flex", cursor: "help", borderBottom: "1px dotted var(--mantine-color-gray-6)", paddingBottom: 1 }
            : { cursor: "help", textDecoration: "underline dotted var(--mantine-color-gray-6)", textUnderlineOffset: 3 }}
        >
          {children}
        </span>
      )}
    </TermPopover>
  );
}

/**
 * A column header with a small (i) icon; its short definition opens on hover, focus or tap, with "More..." to the
 * drawer. A header without an entry is marked data-guide-missing.
 */
export function HelpHeader({ page, term, children }: { page: GuideId; term: string; children?: React.ReactNode }) {
  const entry = guideEntry(page, term);
  if (!entry) {
    return <span data-guide-missing={term}>{children ?? term}</span>;
  }
  return (
    <Group gap={4} wrap="nowrap" component="span" data-guide-entry={term} style={{ display: "inline-flex" }}>
      <span>{children ?? term}</span>
      <TermPopover page={page} entry={entry}>
        {(target) => (
          <ActionIcon {...target} variant="subtle" size="xs" color="gray" aria-label={`What "${term}" means`}>
            <IconInfoCircle size={14} />
          </ActionIcon>
        )}
      </TermPopover>
    </Group>
  );
}

// ---------------- the first-visit hint ----------------

export const HINT_KEY = "regbridge.guide.hintDismissed";
export const HINT_TEXT = "Hover any underlined term for its meaning, or use ‘How to read this page’.";

/** Whether the hint was dismissed; storage may be unavailable (then it shows, and closing hides it for this page view). */
export function readHintDismissed(): boolean {
  try {
    return window.localStorage.getItem(HINT_KEY) === "1";
  } catch {
    return false;
  }
}

function storeHintDismissed(): void {
  try {
    window.localStorage.setItem(HINT_KEY, "1");
  } catch {
    // private mode or blocked storage: it just shows again next time
  }
}

/** One dismissible line on a first visit; once closed it stays closed (remembered in this browser). */
export function FirstVisitHint() {
  const [dismissed, setDismissed] = useState(readHintDismissed);
  if (dismissed) {
    return null;
  }
  return (
    <Alert
      variant="light"
      color="blue"
      icon={<IconInfoCircle size={18} />}
      withCloseButton
      closeButtonLabel="Dismiss the hint"
      onClose={() => {
        storeHintDismissed();
        setDismissed(true);
      }}
      py={6}
      mb="sm"
    >
      <Text size="sm">{HINT_TEXT}</Text>
    </Alert>
  );
}
