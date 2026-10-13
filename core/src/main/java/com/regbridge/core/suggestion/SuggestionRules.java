package com.regbridge.core.suggestion;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.suggestion.SuggestionRunResult.ItemResult;

/**
 * The pure rules of a submission (no database): request validation (malformed input = 400 for the whole
 * request) and the per-item classification (data conditions = a skip with a reason, in SkipReason order).
 */
final class SuggestionRules {

	static final int MAX_SUGGESTIONS = 200;
	static final int MAX_MODEL_LENGTH = 100;
	static final int MAX_KEY_LENGTH = 200;
	static final int MAX_RATIONALE_LENGTH = 1000;
	static final int MAX_FLAGS = 5;
	static final int MAX_FLAG_LENGTH = 200;

	/** A validated suggestion: confidence rounded to 3 decimals, texts trimmed, no flags = null. */
	record Suggestion(int index, UUID requirementId, UUID artifactId, BigDecimal confidence, String rationale,
			List<String> flags) {
	}

	record Requirement(UUID id, boolean current, boolean synthetic, UUID currentVersionId) {
	}

	record Artifact(UUID id, UUID productId, LocalDate expirationDate, boolean synthetic, UUID newestVersionId) {
	}

	record Existing(UUID id, MappingStatus status) {
	}

	record Pair(UUID left, UUID right) {
	}

	/** What the database knows about the submitted ids, loaded in bulk. */
	record Facts(Map<UUID, Requirement> requirements, Map<UUID, Artifact> artifacts,
			Map<Pair, UUID> notApplicable, Map<Pair, Existing> existing) {
	}

	/** Per suggestion: a skip, or null = to be created. */
	record Classified(Suggestion suggestion, ItemResult skip) {
	}

	private SuggestionRules() {
	}

	// ---------------- validation ----------------

	static String model(String field, String value) {
		if (value == null || value.isBlank()) {
			throw new InvalidInputException("Field '%s' is required.".formatted(field));
		}
		String trimmed = value.strip();
		if (trimmed.length() > MAX_MODEL_LENGTH) {
			throw new InvalidInputException("Field '%s' has %d characters; the maximum is %d."
					.formatted(field, trimmed.length(), MAX_MODEL_LENGTH));
		}
		return trimmed;
	}

	static String idempotencyKey(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.strip();
		if (trimmed.isEmpty() || trimmed.length() > MAX_KEY_LENGTH) {
			throw new InvalidInputException("Field 'idempotencyKey' must be 1 to %d characters.".formatted(MAX_KEY_LENGTH));
		}
		return trimmed;
	}

	static List<Suggestion> suggestions(List<SubmitSuggestionsRequest.Item> items) {
		if (items == null || items.isEmpty()) {
			throw new InvalidInputException("Field 'suggestions' must contain at least one suggestion.");
		}
		if (items.size() > MAX_SUGGESTIONS) {
			throw new InvalidInputException("A run has at most %d suggestions; got %d.".formatted(MAX_SUGGESTIONS, items.size()));
		}
		List<Suggestion> result = new ArrayList<>();
		for (int i = 0; i < items.size(); i++) {
			SubmitSuggestionsRequest.Item item = items.get(i);
			String at = "suggestions[%d]".formatted(i);
			if (item == null || item.requirementId() == null) {
				throw new InvalidInputException("Field '%s.requirementId' is required.".formatted(at));
			}
			if (item.artifactId() == null) {
				throw new InvalidInputException("Field '%s.artifactId' is required.".formatted(at));
			}
			if (item.confidence() == null) {
				throw new InvalidInputException("Field '%s.confidence' is required.".formatted(at));
			}
			BigDecimal confidence = item.confidence().setScale(3, RoundingMode.HALF_UP);
			if (confidence.signum() < 0 || confidence.compareTo(BigDecimal.ONE) > 0) {
				throw new InvalidInputException("Field '%s.confidence' must be between 0 and 1; got %s."
						.formatted(at, item.confidence().toPlainString()));
			}
			if (item.rationale() == null || item.rationale().isBlank()) {
				throw new InvalidInputException("Field '%s.rationale' is required.".formatted(at));
			}
			String rationale = item.rationale().strip();
			if (rationale.length() > MAX_RATIONALE_LENGTH) {
				throw new InvalidInputException("Field '%s.rationale' has %d characters; the maximum is %d."
						.formatted(at, rationale.length(), MAX_RATIONALE_LENGTH));
			}
			result.add(new Suggestion(i, item.requirementId(), item.artifactId(), confidence, rationale,
					flags(at, item.flags())));
		}
		return result;
	}

	static List<String> flags(String at, List<String> flags) {
		if (flags == null || flags.isEmpty()) {
			return null;
		}
		if (flags.size() > MAX_FLAGS) {
			throw new InvalidInputException("Field '%s.flags' has %d flags; the maximum is %d.".formatted(at, flags.size(), MAX_FLAGS));
		}
		List<String> trimmed = new ArrayList<>();
		for (String flag : flags) {
			if (flag == null || flag.isBlank()) {
				throw new InvalidInputException("Field '%s.flags' must not contain blank flags.".formatted(at));
			}
			String f = flag.strip();
			if (f.length() > MAX_FLAG_LENGTH) {
				throw new InvalidInputException("Field '%s.flags' has a flag of %d characters; the maximum is %d."
						.formatted(at, f.length(), MAX_FLAG_LENGTH));
			}
			trimmed.add(f);
		}
		return List.copyOf(trimmed);
	}

	// ---------------- classification ----------------

	/** Each suggestion: the first skip reason that applies (SkipReason order), or none = create. */
	static List<Classified> classify(List<Suggestion> suggestions, Facts facts, LocalDate today, boolean serviceSynthetic) {
		Map<Pair, Integer> firstIndex = new HashMap<>();
		List<Classified> result = new ArrayList<>();
		for (Suggestion s : suggestions) {
			result.add(new Classified(s, skip(s, facts, today, serviceSynthetic, firstIndex)));
		}
		return result;
	}

	private static ItemResult skip(Suggestion s, Facts facts, LocalDate today, boolean serviceSynthetic,
			Map<Pair, Integer> firstIndex) {
		Pair pair = new Pair(s.requirementId(), s.artifactId());
		Integer first = firstIndex.putIfAbsent(pair, s.index());
		if (first != null) {
			ItemResult r = ItemResult.skipped(s.index(), SkipReason.duplicate_in_batch);
			return new ItemResult(r.index(), r.result(), null, null, r.reason(), null, null, null, null, null, first);
		}
		Requirement requirement = facts.requirements().get(s.requirementId());
		if (requirement == null) {
			return ItemResult.skipped(s.index(), SkipReason.requirement_not_found);
		}
		Artifact artifact = facts.artifacts().get(s.artifactId());
		if (artifact == null) {
			return ItemResult.skipped(s.index(), SkipReason.artifact_not_found);
		}
		if (requirement.synthetic() != artifact.synthetic() || requirement.synthetic() != serviceSynthetic) {
			return ItemResult.skipped(s.index(), SkipReason.synthetic_real_mix);
		}
		if (!requirement.current()) {
			return new ItemResult(s.index(), "skipped", null, null, SkipReason.requirement_superseded, null, null,
					requirement.currentVersionId(), null, null, null);
		}
		if (artifact.expirationDate() != null && !artifact.expirationDate().isAfter(today)) {
			return new ItemResult(s.index(), "skipped", null, null, SkipReason.artifact_expired, null, null, null,
					artifact.newestVersionId(), null, null);
		}
		UUID decision = facts.notApplicable().get(new Pair(s.requirementId(), artifact.productId()));
		if (decision != null) {
			return new ItemResult(s.index(), "skipped", null, null, SkipReason.not_applicable, null, null, null, null,
					decision, null);
		}
		Existing existing = facts.existing().get(pair);
		if (existing != null) {
			return ItemResult.skipped(s.index(), SkipReason.pair_exists).withExisting(existing.id(), existing.status());
		}
		return null;
	}
}
