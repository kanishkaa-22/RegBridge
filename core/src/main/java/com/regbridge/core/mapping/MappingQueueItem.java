package com.regbridge.core.mapping;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.requirement.ContextPiece;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One entry of the review queue, as returned by GET /api/mappings.
 *
 * @param carriedForwardFrom for origin carried_forward: the earlier approved mapping it was carried forward from
 * @param rationale          for an AI suggestion: why the AI thinks the pair matches
 * @param flags              for an AI suggestion: its warnings for the reviewer (empty if none)
 * @param createdById        who created the mapping (the AI service for a suggestion; null for imported ones): the
 *                           UI disables approve and reject on one's own mappings (maker-checker; the server refuses too)
 * @param suggestion         for an AI suggestion: the run and model that submitted it; null otherwise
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
		UUID createdById,
		String note,
		UUID carriedForwardFrom,
		String rationale,
		List<String> flags,
		SuggestionRef suggestion) {

	/** The requirement side; verbatimText is passed through unchanged, context is the words printed around it. */
	@Schema(name = "MappingQueueItemRequirementSummary")
	public record RequirementSummary(
			UUID id,
			String regulationCitation,
			String section,
			String verbatimText,
			List<ContextPiece> context,
			boolean current) {
	}

	public record SuggestionRef(UUID runId, String model, String modelVersion) {
	}

	/** The artifact side. */
	public record ArtifactSummary(
			UUID id,
			String productCode,
			ArtifactType type,
			String code,
			int version,
			String title) {
	}
}
