import type { components } from "../api/schema";

export type Cell = components["schemas"]["CoverageCell"];

export interface MatrixRow {
  requirementId: string;
  regulationCitation: string;
  section: string;
  cells: Record<string, Cell | undefined>;
}

/** Natural order: "Regulation 2" before "Regulation 10" (the server sorts as text; an open item there). */
const natural = new Intl.Collator("en", { numeric: true, sensitivity: "base" });

/**
 * Requirement x product from the flat list of cells: products as columns (by code), requirements as rows grouped by
 * regulation, sections in natural order.
 */
export function buildMatrix(cells: readonly Cell[]): { products: string[]; rows: MatrixRow[] } {
  const products = [...new Set(cells.map((cell) => cell.productCode ?? "?"))].sort(natural.compare);
  const byRequirement = new Map<string, MatrixRow>();
  for (const cell of cells) {
    const key = cell.requirementId ?? "?";
    let row = byRequirement.get(key);
    if (!row) {
      row = { requirementId: key, regulationCitation: cell.regulationCitation ?? "", section: cell.section ?? "", cells: {} };
      byRequirement.set(key, row);
    }
    row.cells[cell.productCode ?? "?"] = cell;
  }
  const rows = [...byRequirement.values()].sort(
    (a, b) => natural.compare(a.regulationCitation, b.regulationCitation) || natural.compare(a.section, b.section),
  );
  return { products, rows };
}

export const STATUS_LOOK = {
  covered: { color: "green", label: "Covered" },
  pending: { color: "yellow", label: "Pending review" },
  uncovered: { color: "red", label: "Uncovered" },
  not_applicable: { color: "gray", label: "Not applicable" },
} as const;

/** The guide entry (pages coverage and dashboard) for each status. */
export const STATUS_TERM = {
  covered: "Covered",
  pending: "Pending review",
  uncovered: "Uncovered",
  not_applicable: "Not applicable (n/a)",
} as const;

export const REASON_TEXT: Record<string, string> = {
  no_mappings: "No mapping at all",
  all_rejected: "Every mapping was rejected",
  approved_version_not_in_force: "Approved only for an artifact version not in force on this date",
  only_expired_versions: "Approved only for expired artifact versions",
};
