package com.regbridge.core.requirement;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.mapping.MappingQueueItem;

/**
 * GET /api/requirements/{id}: the full verbatim text, its regulation, the version history
 * (supersedes chain, oldest first, including this version) and the mappings pointing to it.
 */
public record RequirementDetail(
		UUID id,
		String section,
		String verbatimText,
		String source,
		String url,
		Instant retrievalDate,
		boolean current,
		UUID supersedesId,
		boolean synthetic,
		RegulationRef regulation,
		List<Version> versions,
		List<MappingQueueItem> mappings) {

	public record RegulationRef(UUID id, String citation, String title, String docType, String regulatorCode,
			boolean synthetic) {
	}

	/** One version in the supersedes chain; each keeps its own verbatim text. */
	public record Version(UUID id, String section, String verbatimText, boolean current, UUID supersedesId,
			Instant retrievalDate, boolean synthetic) {
	}
}
