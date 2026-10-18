import type { components } from "./schema";

/** A Problem Detail (RFC 9457) as the backend sends it; some types add members (mappingId, reviewedBy, ...). */
export type Problem = components["schemas"]["ProblemDetail"];

export const PROBLEM_PREFIX = "urn:regbridge:problem:";

export function isProblem(value: unknown): value is Problem {
  return (
    typeof value === "object" &&
    value !== null &&
    typeof (value as { type?: unknown }).type === "string" &&
    (value as { type: string }).type.startsWith(PROBLEM_PREFIX) &&
    typeof (value as { status?: unknown }).status === "number"
  );
}

/** "urn:regbridge:problem:mapping-already-decided" -> "mapping-already-decided" */
export function problemName(problem: Problem): string {
  return problem.type.slice(PROBLEM_PREFIX.length);
}

/** A member a problem type adds, e.g. retryAfterSeconds. */
export function problemMember<T>(problem: Problem, name: string): T | undefined {
  return (problem as Record<string, unknown>)[name] as T | undefined;
}
