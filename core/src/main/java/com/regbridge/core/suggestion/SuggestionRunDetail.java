package com.regbridge.core.suggestion;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.mapping.MappingStatus;

/** GET /api/suggestion-runs/{id}: the run and the mappings it created, with their current status. */
public record SuggestionRunDetail(SuggestionRunResult.SuggestionRunSummary run, List<RunMapping> mappings) {

	/** requirementCurrent = false: the wording was replaced after the run (see GET /api/impacts). */
	public record RunMapping(UUID id, String section, boolean requirementCurrent, String productCode,
			String artifactCode, int artifactVersion, BigDecimal confidence, MappingStatus status, String rationale,
			List<String> flags) {
	}
}
