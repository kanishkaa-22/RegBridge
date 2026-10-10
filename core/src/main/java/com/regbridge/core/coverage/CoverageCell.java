package com.regbridge.core.coverage;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One row of GET /api/coverage: how well one current requirement is met by one product.
 *
 * @param status                 the reported result; not_applicable when a confirmed decision says so
 * @param reason                 why the cell is uncovered (null otherwise)
 * @param statusIfApplicable     what the cell would be without the not-applicable decision (the mapping rule)
 * @param reasonIfApplicable     the uncovered reason without the decision
 * @param coveringArtifacts      approved artifact versions in force on asOf, e.g. ["CVP-W01 v2"]
 * @param hasApprovedMappings    any approved mapping for the pair (any artifact version); together with
 *                               not_applicable this is a contradiction to clean up
 * @param lastRejection          the latest rejected mapping, or null
 * @param applicability          "not_applicable" (confirmed decision), "under_review" (pending proposal) or
 *                               "assumed" (no decision: the requirement is assumed to apply)
 * @param applicabilityDecision  the active decision behind not_applicable / under_review, or null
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
		CoverageStatus statusIfApplicable,
		CoverageReason reasonIfApplicable,
		int approvedInForce,
		int approvedOtherVersions,
		int pending,
		int rejected,
		List<String> coveringArtifacts,
		boolean hasApprovedMappings,
		LastRejection lastRejection,
		String applicability,
		ApplicabilityDecisionRef applicabilityDecision,
		boolean synthetic) {

	public record LastRejection(String artifact, String comment, Instant reviewedAt) {
	}

	/** decidedBy / decidedAt are null while the decision is under review. */
	public record ApplicabilityDecisionRef(UUID id, String reason, String decidedBy, Instant decidedAt) {
	}
}
