package com.regbridge.core.impact;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One row of GET /api/impacts: a decision on old wording or an old artifact version that needs
 * reassessment on the new one.
 *
 * @param id                 "mapping:{id}" or "applicability:{id}" (the source record)
 * @param progress           what exists on the new version: none, pending, approved, rejected, not_applicable
 * @param changeDate         requirement items: the new wording's retrieval date (India); artifact items: the
 *                           old version's expiration date (or the new version's start if it has none)
 * @param daysUntilChange    changeDate minus today; negative = the change is already in effect
 * @param source             the old decision (approved mapping or confirmed not-applicable decision)
 * @param target             where it would be carried forward: current wording and newest non-expired version
 * @param newVersionDecision the record that decides, or is pending on, the new version (null ids if none)
 * @param wording            requirement items only: old and new wording with a word-level diff
 * @param carryForward       the carry-forward endpoint while nothing exists on the new version, else null
 */
public record ImpactItem(
		String id,
		ImpactType type,
		ImpactState state,
		ImpactProgress progress,
		ImpactUrgency urgency,
		LocalDate changeDate,
		long daysUntilChange,
		RegulationRef regulation,
		ProductRef product,
		Source source,
		Target target,
		NewVersionDecision newVersionDecision,
		Wording wording,
		String carryForward,
		boolean synthetic) {

	@Schema(name = "ImpactItemRegulationRef")
	public record RegulationRef(UUID id, String citation) {
	}

	@Schema(name = "ImpactItemProductRef")
	public record ProductRef(UUID id, String code) {
	}

	@Schema(name = "ImpactItemRequirementRef")
	public record RequirementRef(UUID id, String section, boolean current) {
	}

	public record SourceArtifact(UUID id, String type, String code, int version, LocalDate expirationDate) {
	}

	public record TargetArtifact(UUID id, String code, int version, LocalDate effectiveDate) {
	}

	/** kind "mapping" (an approved mapping) or "applicability" (a confirmed not-applicable decision). */
	public record Source(String kind, UUID id, RequirementRef requirement, SourceArtifact artifact, String decidedBy,
			Instant decidedAt) {
	}

	/** artifact is null for a not-applicable source, or when every version of the artifact has expired. */
	public record Target(RequirementRef requirement, TargetArtifact artifact) {
	}

	/** carriedForward: that record was carried forward from this item's source. */
	public record NewVersionDecision(UUID mappingId, UUID applicabilityDecisionId, boolean carriedForward) {
	}

	public record Wording(String oldText, String newText, List<WordDiff.Segment> diff) {
	}
}
