package com.regbridge.core.requirement;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.impact.WordDiff;
import com.regbridge.core.mapping.MappingQueueItem;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * GET /api/requirements/{id}: the full verbatim text, its context (the words printed around it that it needs, never
 * part of the text; empty when none), its regulation, the version history
 * (supersedes chain, oldest first, including this version, each with its word diff from the previous one) and the
 * mappings pointing to it.
 */
public record RequirementDetail(
		UUID id,
		String section,
		String verbatimText,
		List<ContextPiece> context,
		String source,
		String url,
		Instant retrievalDate,
		boolean current,
		UUID supersedesId,
		boolean synthetic,
		RegulationRef regulation,
		List<Version> versions,
		List<MappingQueueItem> mappings) {

	@Schema(name = "RequirementDetailRegulationRef")
	public record RegulationRef(UUID id, String citation, String title, String docType, String regulatorCode,
			boolean synthetic) {
	}

	/**
	 * One version in the supersedes chain; each keeps its own verbatim text.
	 *
	 * @param changesFromPrevious the word diff from the previous version's text to this one (the same segments as a
	 *                            change impact's wording diff); empty for the first version, which has no previous
	 *                            one (a new version exists only when the wording changed)
	 */
	@Schema(name = "RequirementDetailVersion")
	public record Version(UUID id, String section, String verbatimText, boolean current, UUID supersedesId,
			Instant retrievalDate, boolean synthetic, List<WordDiff.Segment> changesFromPrevious) {

		Version withChangesFrom(Version previous) {
			return new Version(id, section, verbatimText, current, supersedesId, retrievalDate, synthetic,
					WordDiff.diff(previous.verbatimText(), verbatimText));
		}
	}
}
