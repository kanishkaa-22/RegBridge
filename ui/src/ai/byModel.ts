import type { components } from "../api/schema";

export type RunSummary = components["schemas"]["SuggestionRunSummary"];

export interface ModelVersionTotals {
  model: string;
  version: string;
  runs: number;
  suggested: number;
  pending: number;
  approved: number;
  rejected: number;
  /** approved / (approved + rejected), null while nothing is decided */
  approvalRate: number | null;
  /** every run of this version was on synthetic data (the seed or later demo runs) */
  synthetic: boolean;
}

/**
 * The AI's track record per model version, from the runs' own counts: how many of its suggestions are still pending,
 * approved or rejected (their status now). Newest version first. The approval rate is only a first look: it depends
 * on which suggestions reviewers decided (the AI's real evaluation uses the random audit sample).
 */
export function totalsByModelVersion(runs: readonly RunSummary[]): ModelVersionTotals[] {
  const totals = new Map<string, ModelVersionTotals & { newest: string }>();
  for (const run of runs) {
    const key = `${run.model} ${run.modelVersion}`;
    const entry = totals.get(key) ?? {
      model: run.model ?? "?", version: run.modelVersion ?? "?", runs: 0, suggested: 0, pending: 0, approved: 0,
      rejected: 0, approvalRate: null, synthetic: true, newest: "",
    };
    entry.runs++;
    entry.synthetic &&= run.synthetic;
    entry.suggested += run.counts?.created ?? 0;
    entry.pending += run.decided?.pending ?? 0;
    entry.approved += run.decided?.approved ?? 0;
    entry.rejected += run.decided?.rejected ?? 0;
    entry.newest = (run.createdAt ?? "") > entry.newest ? (run.createdAt ?? "") : entry.newest;
    totals.set(key, entry);
  }
  return [...totals.values()]
    .sort((a, b) => b.newest.localeCompare(a.newest))
    .map(({ newest: _newest, ...entry }) => ({
      ...entry,
      approvalRate: entry.approved + entry.rejected > 0 ? entry.approved / (entry.approved + entry.rejected) : null,
    }));
}
