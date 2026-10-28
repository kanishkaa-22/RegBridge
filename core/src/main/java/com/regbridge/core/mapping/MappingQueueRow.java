package com.regbridge.core.mapping;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.artifact.ArtifactType;

/**
 * Flat result of the review-queue query (JPQL constructor projection).
 * JPQL cannot build nested objects, so the service turns this into {@link MappingQueueItem}.
 */
public record MappingQueueRow(
		UUID id,
		MappingStatus status,
		MappingOrigin origin,
		BigDecimal confidence,
		String reviewerName,
		Instant reviewedAt,
		String comment,
		String regulationCitation,
		String section,
		String verbatimText,
		String requirementContext,
		boolean requirementCurrent,
		String productCode,
		ArtifactType artifactType,
		String artifactCode,
		int artifactVersion,
		String artifactTitle,
		boolean synthetic,
		String createdByName,
		String note,
		UUID carriedForwardFrom,
		String rationale,
		String[] flags,
		UUID suggestionRunId,
		String modelName,
		String modelVersion,
		UUID requirementId,
		UUID artifactId,
		UUID createdById) {
}
