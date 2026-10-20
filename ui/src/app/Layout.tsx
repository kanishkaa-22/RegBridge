import { Anchor, Badge, Box, Button, Group, Menu, Text, Title } from "@mantine/core";
import { IconChevronDown, IconKey, IconLogout } from "@tabler/icons-react";
import { Link, NavLink, Outlet, useNavigate } from "react-router";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { FirstVisitHint, GuideProvider } from "../help/PageGuide";

const NAV: { to: string; label: string; adminOnly?: boolean }[] = [
  { to: "/", label: "Dashboard" },
  { to: "/queue", label: "Review queue" },
  { to: "/requirements", label: "Requirements" },
  { to: "/coverage", label: "Coverage" },
  { to: "/impacts", label: "Change impacts" },
  { to: "/imports", label: "Imports" },
  { to: "/ai-runs", label: "AI runs" },
  { to: "/ai-evidence", label: "AI evidence" },
  { to: "/admin", label: "Administration", adminOnly: true },
];

/**
 * The frame around every page: the app name, the synthetic-data marker, the user menu. A plain header, not Mantine's
 * AppShell: AppShell sets its offsets through a runtime style element, which the CSP blocks.
 */
export function Layout() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  if (!user) {
    return null;
  }
  return (
    <GuideProvider>
      <Box component="header" h={56} px="md" bg="white" style={{ borderBottom: "1px solid var(--mantine-color-gray-3)" }}>
        <Group h="100%" justify="space-between">
          <Group gap="sm">
            <Anchor component={Link} to="/" underline="never" c="dark">
              <Title order={3}>RegBridge</Title>
            </Anchor>
            <Group gap="md" ml="md" component="nav" aria-label="Main">
              {NAV.filter((item) => !item.adminOnly || can(user.role, "admin")).map((item) => (
                <Anchor key={item.to} component={NavLink} to={item.to} end={item.to === "/"} size="sm">
                  {item.label}
                </Anchor>
              ))}
            </Group>
            {user.synthetic && (
              <Badge color="orange" variant="light" title="Fictitious demo data, not real regulation">
                Synthetic data
              </Badge>
            )}
          </Group>
          <Menu position="bottom-end" withinPortal>
            <Menu.Target>
              <Button variant="subtle" rightSection={<IconChevronDown size={16} />}>
                <Text size="sm" fw={500}>
                  {user.displayName}
                </Text>
                <Badge ml="xs" size="sm" variant="outline">
                  {user.role}
                </Badge>
              </Button>
            </Menu.Target>
            <Menu.Dropdown>
              <Menu.Label>{user.email}</Menu.Label>
              {can(user.role, "changeOwnPassword") && (
                <Menu.Item leftSection={<IconKey size={16} />} onClick={() => navigate("/change-password")}>
                  Change password
                </Menu.Item>
              )}
              <Menu.Item
                leftSection={<IconLogout size={16} />}
                onClick={async () => {
                  await logout();
                  navigate("/login", { replace: true });
                }}
              >
                Log out
              </Menu.Item>
            </Menu.Dropdown>
          </Menu>
        </Group>
      </Box>
      <Box component="main" p="md" maw={1400} mx="auto">
        <FirstVisitHint />
        <Outlet />
      </Box>
    </GuideProvider>
  );
}
