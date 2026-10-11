package com.regbridge.core.applicability;

import java.time.Instant;
import java.util.UUID;

/** Flat JPQL projection of {@link ApplicabilityQueries#SELECT}; shaped into {@link ApplicabilityItem}. */
public record ApplicabilityRow(
		UUID id,
		ApplicabilityKind kind,
		ApplicabilityStatus status,
		UUID requirementId,
		String citation,
		String section,
		boolean requirementCurrent,
		UUID productId,
		String productCode,
		String reason,
		UUID createdById,
		String createdByName,
		Instant createdAt,
		UUID reviewerId,
		String reviewerName,
		Instant reviewedAt,
		String reviewComment,
		UUID supersedesId,
		UUID withdrawalId,
		ApplicabilityStatus withdrawalStatus,
		boolean synthetic,
		UUID carriedForwardFrom) {
}
