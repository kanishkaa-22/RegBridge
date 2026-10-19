package com.regbridge.core.training;

import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.training.TrainingExample.RequirementRef;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One confirmed "not applicable" decision (GET /api/training-examples/not-applicable). The AI service does not
 * use these as text-matching negatives (the issue is scope, not wording); it uses them for skips and to check
 * its exclusion and product-line signals.
 *
 * @param decidedAt when the second reviewer confirmed it (UTC)
 * @param withdrawn true once a confirmed withdrawal has undone it. A withdrawal doesn't change decidedAt, so a
 *                  client that only fetches decisions after a date must refetch this list in full.
 */
public record NotApplicableExample(
		UUID decisionId,
		Instant decidedAt,
		String reason,
		boolean withdrawn,
		RequirementRef requirement,
		ProductRef product,
		boolean synthetic) {

	@Schema(name = "NotApplicableExampleProductRef")
	public record ProductRef(UUID id, String code, String name, String lineOfBusiness) {
	}
}
