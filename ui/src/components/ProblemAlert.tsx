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
    // administration: what the rule protects, and what to do instead
    case "last-active-admin":
      return "RegBridge always keeps at least one active admin, so someone can still manage users. Make another "
        + "user admin first, then try again.";
    case "not-allowed-on-self":
      return "Admins can't deactivate themselves or reset their own password, so nobody locks themselves out by "
        + "mistake. Use Change password in your user menu, or ask another admin.";
    case "user-already-exists":
      return "Email addresses are unique (upper and lower case count as the same). Search the list for the existing "
        + "user; reactivate them if they were deactivated.";
    case "already-active":
    case "already-inactive":
    case "api-key-already-revoked":
      return "Someone changed this a moment ago. Reload the list to see the current state.";
    case "service-account-has-no-password":
      return "Service accounts log in with an API key, never a password. Create a new key on the Service accounts tab.";
    case "service-account-role-fixed":
      return "A service account always keeps the role service. Create a person's account for a person.";
    case "too-many-active-keys":
      return "A service account has at most 2 working keys (enough to rotate). Revoke the old key once the service "
        + "uses the new one, then create another.";
    // regulation import
    case "document-already-exists":
      return "These exact bytes were uploaded before. Use the stored document instead of a new upload.";
    case "document-already-imported":
      return "A confirmed import already used this document; a document is imported only once.";
    case "document-too-large":
      return "Documents can be at most 20 MB. Split the document or upload the relevant part.";
    case "unsupported-document-format":
      return "Upload the document as PDF, HTML or plain text.";
    case "import-pending-exists":
      return "One import per regulation can wait at a time. Confirm, reject or cancel the pending one first.";
    case "import-stale":
      return "The regulation changed after this import was created (another import was confirmed). Reject or cancel "
        + "it and create a new one against the current wording.";
    case "import-already-decided":
      return "Someone decided this import a moment ago. Reload the page to see the result.";
    case "maker-checker":
      return "A different reviewer must decide it (maker-checker).";
    case "not-import-creator":
      return "Only the reviewer who created the import can cancel it; reject it instead.";
    case "import-match-invalid":
      return "Check the section names against the regulation's current sections.";
    case "service-account-inactive":
      return "Reactivate the service account on the Users tab first.";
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
