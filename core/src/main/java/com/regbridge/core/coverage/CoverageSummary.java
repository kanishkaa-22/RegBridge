package com.regbridge.core.coverage;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** GET /api/coverage/summary: counts per status, per uncovered reason, per product and regulation. */
public record CoverageSummary(
		LocalDate asOf,
		String note,
		Cells cells,
		UncoveredByReason uncoveredByReason,
		Applicability applicability,
		Requirements requirements,
		List<ProductCounts> byProduct,
		List<RegulationCounts> byRegulation,
		UpcomingRegulations upcomingRegulations,
		long syntheticCells) {

	public record Cells(long total, long covered, long pending, long uncovered, long notApplicable) {
	}

	public record UncoveredByReason(long no_mappings, long all_rejected, long approved_version_not_in_force,
			long only_expired_versions) {
	}

	/**
	 * @param underReview                      cells with a pending not-applicable proposal (still counted
	 *                                         by their mapping status)
	 * @param notApplicableWithApprovedMappings not-applicable cells that still have approved mappings: a
	 *                                         contradiction to clean up (GET /api/coverage?status=not_applicable&hasApprovedMappings=true)
	 */
	public record Applicability(long underReview, long notApplicableWithApprovedMappings) {
	}

	/**
	 * Roll-up per requirement over the products where it applies: covered in all of them, in some, or in
	 * none; notApplicable = the requirement applies to none of the listed products.
	 */
	public record Requirements(long total, long fullyCovered, long partlyCovered, long notCovered, long notApplicable) {
	}

	public record ProductCounts(UUID productId, String productCode, long covered, long pending, long uncovered,
			long notApplicable) {
	}

	public record RegulationCounts(UUID regulationId, String citation, long covered, long pending, long uncovered,
			long notApplicable) {
	}

	/** Regulations that take effect after asOf: not in the counts above. */
	public record UpcomingRegulations(int count, String note, List<UpcomingRegulation> items) {
	}

	public record UpcomingRegulation(UUID regulationId, String citation, LocalDate effectiveDate) {
	}
}
