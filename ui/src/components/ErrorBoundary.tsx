import { Component, type ReactNode } from "react";
import { Alert, Button, Container, Text } from "@mantine/core";

/** Catches a crash while drawing a page: a plain message and a reload button, never the stack trace. */
export class ErrorBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false };

  static getDerivedStateFromError() {
    return { failed: true };
  }

  componentDidCatch(error: unknown) {
    // for the developer console only
    console.error("UI error", error);
  }

  render() {
    if (!this.state.failed) {
      return this.props.children;
    }
    return (
      <Container size="sm" py="xl">
        <Alert color="red" title="This page could not be shown" role="alert">
          <Text size="sm">Something went wrong in the page itself. Reload to try again.</Text>
          <Button mt="md" variant="light" onClick={() => window.location.reload()}>
            Reload
          </Button>
        </Alert>
      </Container>
    );
  }
}
