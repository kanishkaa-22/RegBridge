package com.regbridge.core.coverage;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One row of GET /api/coverage: how well one current requirement is met by one product.
 *
 * @param coveringArtifacts approved artifact versions in force on asOf, e.g. ["CVP-W01 v2"]
 * @param lastRejection     the latest rejected mapping (often the reason a pair doesn't apply), or null
 * @param applicability     always "assumed" until applicability decisions are recorded
 */
public record CoverageCell(
		UUID requirementId,
		UUID regulationId,
		String regulationCitation,
		String section,
		UUID productId,
		String productCode,
		CoverageStatus status,
		CoverageReason reason,
		int approvedInForce,
		int approvedOtherVersions,
		int pending,
		int rejected,
		List<String> coveringArtifacts,
		LastRejection lastRejection,
		String applicability,
		boolean synthetic) {

	public record LastRejection(String artifact, String comment, Instant reviewedAt) {
	}
}
