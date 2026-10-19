package com.regbridge.core.requirement;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * GET /api/regulations/{id}: the regulation, its regulator, and summaries of all its
 * requirements (current and superseded). The full text is in the requirement detail.
 */
public record RegulationDetail(
		UUID id,
		String citation,
		String title,
		String docType,
		LocalDate publishedDate,
		LocalDate effectiveDate,
		LocalDate repealedDate,
		String url,
		RegulatorSummary regulator,
		List<RequirementSummary> requirements,
		boolean synthetic) {

	public record RegulatorSummary(String code, String name, String jurisdiction, boolean synthetic) {
	}

	/** No text here on purpose: regulations can have hundreds of requirements. */
	@Schema(name = "RegulationDetailRequirementSummary")
	public record RequirementSummary(UUID id, String section, boolean current, Instant retrievalDate,
			boolean synthetic) {
	}
}
