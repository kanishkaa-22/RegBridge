package com.regbridge.core.requirement;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One row of GET /api/requirements. verbatimText is passed through unchanged; context: the words printed around it
 * that it needs (headings, cross-references, lead-ins; never part of verbatimText; empty when none).
 * rank is the search relevance (ts_rank_cd) when q is given, otherwise null.
 */
public record RequirementListItem(
		UUID id,
		UUID regulationId,
		String regulationCitation,
		String section,
		String verbatimText,
		List<ContextPiece> context,
		boolean current,
		Instant retrievalDate,
		Float rank,
		boolean synthetic) {

	/** Used by the JPQL list query (no search, so no rank; the context as stored jsonb). */
	public RequirementListItem(UUID id, UUID regulationId, String regulationCitation, String section,
			String verbatimText, String context, boolean current, Instant retrievalDate, boolean synthetic) {
		this(id, regulationId, regulationCitation, section, verbatimText, ContextPiece.parse(context), current,
				retrievalDate, null, synthetic);
	}
}
