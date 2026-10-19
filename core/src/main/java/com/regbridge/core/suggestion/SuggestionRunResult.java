package com.regbridge.core.suggestion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.regbridge.core.mapping.MappingStatus;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Response of POST /api/suggestion-runs: the run and one result per submitted suggestion, in request order.
 * For an idempotent retry (replayed = true, HTTP 200) the run is the original one and items is null:
 * per-item results are not stored (the run keeps its counts; GET /api/suggestion-runs/{id} lists its mappings).
 */
public record SuggestionRunResult(SuggestionRunSummary run, List<ItemResult> items, boolean replayed) {

	/** "created" with mappingId and the stored confidence, or "skipped" with a reason and its details. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record ItemResult(
			int index,
			String result,
			UUID mappingId,
			BigDecimal confidence,
			SkipReason reason,
			UUID existingMappingId,
			MappingStatus existingStatus,
			UUID currentVersionId,
			UUID newestVersionId,
			UUID decisionId,
			Integer firstIndex) {

		static ItemResult created(int index, UUID mappingId, BigDecimal confidence) {
			return new ItemResult(index, "created", mappingId, confidence, null, null, null, null, null, null, null);
		}

		static ItemResult skipped(int index, SkipReason reason) {
			return new ItemResult(index, "skipped", null, null, reason, null, null, null, null, null, null);
		}

		ItemResult withExisting(UUID mappingId, MappingStatus status) {
			return new ItemResult(index, result, null, null, reason, mappingId, status, null, null, null, null);
		}
	}

	/** Shared by the submission response, the list and the detail. */
	public record SuggestionRunSummary(
			UUID id,
			String model,
			String modelVersion,
			String idempotencyKey,
			Person createdBy,
			Instant createdAt,
			Counts counts,
			Map<String, Long> skippedByReason,
			Decided decided,
			boolean synthetic) {
	}

	@Schema(name = "SuggestionRunResultPerson")
	public record Person(UUID id, String name) {
	}

	@Schema(name = "SuggestionRunResultCounts")
	public record Counts(int submitted, int created, int skipped) {
	}

	/** What reviewers have done with the run's created mappings so far (a first view of the AI's accuracy). */
	public record Decided(long pending, long approved, long rejected) {
	}
}
