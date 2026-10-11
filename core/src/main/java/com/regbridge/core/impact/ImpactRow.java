package com.regbridge.core.impact;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One row of change_impacts(today, due_soon_days) (V6), in the function's column order. */
public record ImpactRow(
		UUID itemId,
		String sourceKind,
		String impactType,
		UUID regulationId,
		String citation,
		UUID productId,
		String productCode,
		UUID oldRequirementId,
		String oldSection,
		UUID newRequirementId,
		String newSection,
		String oldText,
		String newText,
		UUID sourceArtifactId,
		String sourceArtifactType,
		String sourceArtifactCode,
		Integer sourceArtifactVersion,
		LocalDate sourceExpirationDate,
		UUID targetArtifactId,
		Integer targetArtifactVersion,
		LocalDate targetEffectiveDate,
		String sourceReviewedBy,
		Instant sourceReviewedAt,
		String progress,
		String state,
		UUID decisionMappingId,
		UUID decisionApplicabilityId,
		boolean carriedForward,
		String urgency,
		LocalDate changeDate,
		boolean synthetic) {
}
