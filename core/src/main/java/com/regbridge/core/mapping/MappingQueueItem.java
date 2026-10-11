package com.regbridge.core.mapping;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.artifact.ArtifactType;

/**
 * One entry of the review queue, as returned by GET /api/mappings.
 *
 * @param carriedForwardFrom for origin carried_forward: the earlier approved mapping it was carried forward from
 */
public record MappingQueueItem(
		UUID id,
		MappingStatus status,
		MappingOrigin origin,
		BigDecimal confidence,
		String reviewerName,
		Instant reviewedAt,
		String comment,
		RequirementSummary requirement,
		ArtifactSummary artifact,
		boolean synthetic,
		String createdByName,
		String note,
		UUID carriedForwardFrom) {

	/** The requirement side; verbatimText is passed through unchanged. */
	public record RequirementSummary(
			String regulationCitation,
			String section,
			String verbatimText,
			boolean current) {
	}

	/** The artifact side. */
	public record ArtifactSummary(
			String productCode,
			ArtifactType type,
			String code,
			int version,
			String title) {
	}
}
