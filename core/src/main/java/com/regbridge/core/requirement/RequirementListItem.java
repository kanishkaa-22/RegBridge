package com.regbridge.core.requirement;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of GET /api/requirements. verbatimText is passed through unchanged.
 * rank is the search relevance (ts_rank_cd) when q is given, otherwise null.
 */
public record RequirementListItem(
		UUID id,
		UUID regulationId,
		String regulationCitation,
		String section,
		String verbatimText,
		boolean current,
		Instant retrievalDate,
		Float rank,
		boolean synthetic) {

	/** Used by the JPQL list query (no search, so no rank). */
	public RequirementListItem(UUID id, UUID regulationId, String regulationCitation, String section,
			String verbatimText, boolean current, Instant retrievalDate, boolean synthetic) {
		this(id, regulationId, regulationCitation, section, verbatimText, current, retrievalDate, null, synthetic);
	}
}
