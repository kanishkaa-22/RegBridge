package com.regbridge.core.impact;

import java.time.LocalDate;

/**
 * GET /api/impacts/summary: counts of impact items as of today (India).
 *
 * @param changes how many distinct changes the items come from (open or resolved items, after the filters)
 */
public record ImpactSummary(
		LocalDate asOf,
		int dueSoonDays,
		long total,
		long open,
		long resolved,
		ByType byType,
		OpenByProgress openByProgress,
		OpenByUrgency openByUrgency,
		Changes changes,
		long synthetic) {

	public record ByType(StateCounts requirement_superseded, StateCounts artifact_new_version) {
	}

	public record StateCounts(long open, long resolved) {
	}

	/** Open items: nothing yet on the new version, or a pending proposal waiting for a decision. */
	public record OpenByProgress(long none, long pending) {
	}

	public record OpenByUrgency(long overdue, long due_soon, long upcoming, long no_end_date) {
	}

	/**
	 * @param supersededRequirementsWithItems requirements (counted by their current wording) whose replaced
	 *                                        wording has at least one item
	 * @param artifactFamiliesWithItems       artifact families (product + type + artifact code) with at least one
	 *                                        artifact_new_version item, i.e. a newer version AND an approved
	 *                                        mapping to an older one; families with a newer version but no such
	 *                                        mapping are not counted
	 */
	public record Changes(long supersededRequirementsWithItems, long artifactFamiliesWithItems) {
	}
}
