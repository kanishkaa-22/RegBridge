package com.regbridge.core.coverage;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** GET /api/coverage/summary: counts per status, per uncovered reason, per product and regulation. */
public record CoverageSummary(
		LocalDate asOf,
		String applicability,
		String note,
		Cells cells,
		UncoveredByReason uncoveredByReason,
		Requirements requirements,
		List<ProductCounts> byProduct,
		List<RegulationCounts> byRegulation,
		UpcomingRegulations upcomingRegulations,
		long syntheticCells) {

	public record Cells(long total, long covered, long pending, long uncovered) {
	}

	public record UncoveredByReason(long no_mappings, long all_rejected, long approved_version_not_in_force,
			long only_expired_versions) {
	}

	/** Roll-up per requirement: covered in every listed product, in some, or in none. */
	public record Requirements(long total, long fullyCovered, long partlyCovered, long notCovered) {
	}

	public record ProductCounts(UUID productId, String productCode, long covered, long pending, long uncovered) {
	}

	public record RegulationCounts(UUID regulationId, String citation, long covered, long pending, long uncovered) {
	}

	/** Regulations that take effect after asOf: not in the counts above. */
	public record UpcomingRegulations(int count, String note, List<UpcomingRegulation> items) {
	}

	public record UpcomingRegulation(UUID regulationId, String citation, LocalDate effectiveDate) {
	}
}
