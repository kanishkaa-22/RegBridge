import { Alert, Text } from "@mantine/core";
import { IconAlertTriangle } from "@tabler/icons-react";
import { isProblem, problemMember, problemName, type Problem } from "../api/problem";

/** Extra lines for problem types that carry more than title and detail. */
function extras(problem: Problem): string | null {
  switch (problemName(problem)) {
    case "too-many-login-attempts": {
      const seconds = problemMember<number>(problem, "retryAfterSeconds");
      return seconds ? `You can try again in ${seconds} seconds.` : null;
    }
    case "password-change-required":
      return "Set your own password first.";
    case "access-denied":
      return "Your role does not allow this. Ask an admin if you think it should.";
    case "csrf-invalid":
      return "Reload the page and try again.";
    default:
      return null;
  }
}

/**
 * Shows an error the way people can act on it: the Problem Detail's title and detail (and type-specific hints).
 * Anything that isn't a Problem Detail gets a plain message; a stack trace or raw response is never shown.
 */
export function ProblemAlert({ error, title }: { error: unknown; title?: string }) {
  if (error == null) {
    return null;
  }
  if (isProblem(error)) {
    const hint = extras(error);
    return (
      <Alert color="red" icon={<IconAlertTriangle size={18} />} title={title ?? error.title} role="alert">
        {error.detail && <Text size="sm">{error.detail}</Text>}
        {hint && (
          <Text size="sm" mt={4}>
            {hint}
          </Text>
        )}
      </Alert>
    );
  }
  const network = error instanceof TypeError;
  return (
    <Alert color="red" icon={<IconAlertTriangle size={18} />} title={title ?? "Something went wrong"} role="alert">
      <Text size="sm">
        {network
          ? "The server could not be reached. Check that the backend is running and try again."
          : "The request failed unexpectedly. Try again; if it keeps happening, tell an admin."}
      </Text>
    </Alert>
  );
}
