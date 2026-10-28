package com.regbridge.core.training;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonRawValue;
import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.mapping.MappingOrigin;
import com.regbridge.core.mapping.MappingQueueItem.SuggestionRef;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.requirement.ContextPiece;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One decided mapping as a training example for the AI service (GET /api/training-examples): the decision and
 * the exact texts it was made on. Requirement wording and artifact versions are immutable, so a decision on a
 * superseded wording or an older version is still a valid example for those texts.
 *
 * @param decidedAt          when the reviewer approved or rejected it (UTC)
 * @param comment            the reviewer's comment (required for a rejection; free text)
 * @param flags              the AI's warnings, if it was an AI suggestion (empty otherwise)
 * @param carriedForwardFrom for origin carried_forward: the earlier mapping
 * @param suggestion         for an AI suggestion: the run and model version; null otherwise
 */
public record TrainingExample(
		UUID mappingId,
		MappingStatus status,
		Instant decidedAt,
		MappingOrigin origin,
		BigDecimal confidence,
		String comment,
		List<String> flags,
		UUID carriedForwardFrom,
		SuggestionRef suggestion,
		RequirementRef requirement,
		ArtifactRef artifact,
		boolean synthetic) {

	/**
	 * The requirement wording the decision was made on, with its context (the words printed around it that it needs,
	 * never part of the wording; empty when none).
	 *
	 * @param familyId the first wording of this requirement (start of its supersedes chain): every wording of one
	 *                 requirement has the same familyId, so evaluation can keep them in one group (no leakage)
	 */
	@Schema(name = "TrainingExampleRequirementRef")
	public record RequirementRef(
			UUID id,
			UUID familyId,
			UUID regulationId,
			String citation,
			String section,
			String verbatimText,
			List<ContextPiece> context,
			boolean current) {
	}

	/** The artifact version the decision was made on, with its full text and structured attributes. */
	@Schema(name = "TrainingExampleArtifactRef")
	public record ArtifactRef(
			UUID id,
			UUID productId,
			String productCode,
			String lineOfBusiness,
			ArtifactType type,
			String code,
			int version,
			String title,
			String body,
			@Schema(type = "object", description = "raw JSON object, as stored") @JsonRawValue String attributes,
			LocalDate effectiveDate,
			LocalDate expirationDate) {
	}
}
