import { Anchor, Card, Container, Stack, Text, Title } from "@mantine/core";
import { Link } from "react-router";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";

/** Start page after login (the review queue and the dashboard replace it in the next steps). */
export function HomePage() {
  const { user } = useAuth();
  if (!user) {
    return null;
  }
  return (
    <Container size="md">
      <Stack>
        <Title order={2}>Welcome, {user.displayName}</Title>
        <Card withBorder>
          <Text>
            You are logged in as <b>{user.role}</b>.
            {can(user.role, "review")
              ? " You can review AI suggestions and decide mappings."
              : " You can read everything, including the audit histories."}
          </Text>
        </Card>
        <Text>
          <Anchor component={Link} to="/queue?view=audit">Open the review queue</Anchor> (the audit sample first).
        </Text>
        {can(user.role, "read") && (
          <Text size="sm" c="dimmed">
            API documentation:{" "}
            <Anchor href="/swagger-ui.html" target="_blank" rel="noopener noreferrer">
              Swagger UI
            </Anchor>{" "}
            (each operation lists who may call it)
          </Text>
        )}
      </Stack>
    </Container>
  );
}
