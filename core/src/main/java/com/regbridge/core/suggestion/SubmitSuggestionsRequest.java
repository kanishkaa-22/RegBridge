package com.regbridge.core.suggestion;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Body of POST /api/suggestion-runs: one run of the AI service. idempotencyKey is optional: the same
 * service account sending the same key again gets the original run back (a retry), nothing is written.
 */
public record SubmitSuggestionsRequest(Model model, String idempotencyKey, List<Item> suggestions) {

	@Schema(name = "SubmitSuggestionsRequestModel")
	public record Model(String name, String version) {
	}

	/**
	 * @param confidence 0 to 1, rounded half-up to 3 decimals
	 * @param rationale  why the AI thinks the pair matches (at most 1000 characters)
	 * @param flags      optional warnings for the reviewer (at most 5, each at most 200 characters)
	 */
	@Schema(name = "SubmitSuggestionsRequestItem")
	public record Item(UUID requirementId, UUID artifactId, BigDecimal confidence, String rationale, List<String> flags) {
	}
}
