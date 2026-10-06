package com.regbridge.core.requirement;

import java.time.LocalDate;
import java.util.UUID;

/** One row of GET /api/regulations (built directly by a JPQL constructor projection). */
public record RegulationListItem(
		UUID id,
		String citation,
		String title,
		String docType,
		LocalDate publishedDate,
		LocalDate effectiveDate,
		LocalDate repealedDate,
		String regulatorCode,
		long currentRequirementCount,
		boolean synthetic) {
}
