package com.regbridge.core.suggestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.suggestion.SubmitSuggestionsRequest.Item;
import com.regbridge.core.suggestion.SuggestionRules.Artifact;
import com.regbridge.core.suggestion.SuggestionRules.Classified;
import com.regbridge.core.suggestion.SuggestionRules.Existing;
import com.regbridge.core.suggestion.SuggestionRules.Facts;
import com.regbridge.core.suggestion.SuggestionRules.Pair;
import com.regbridge.core.suggestion.SuggestionRules.Requirement;
import com.regbridge.core.suggestion.SuggestionRules.Suggestion;
import org.junit.jupiter.api.Test;

/** Validation (400 for the whole request) and classification (a skip per item, in order). No Spring. */
class SuggestionRulesTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 10, 14);

	private final UUID current = UUID.randomUUID();
	private final UUID old = UUID.randomUUID();
	private final UUID newer = UUID.randomUUID();
	private final UUID product = UUID.randomUUID();
	private final UUID inForce = UUID.randomUUID();
	private final UUID expired = UUID.randomUUID();
	private final UUID realArtifact = UUID.randomUUID();
	private final UUID decision = UUID.randomUUID();
	private final UUID existingMapping = UUID.randomUUID();
	private final UUID taken = UUID.randomUUID();
	private final UUID notApplicableRequirement = UUID.randomUUID();

	// ---------------- validation ----------------

	@Test
	void confidenceIsRoundedHalfUpTextsTrimmedAndEmptyFlagsBecomeNull() {
		List<Suggestion> s = SuggestionRules.suggestions(List.of(
				new Item(current, inForce, new BigDecimal("0.8235"), "  Matches.  ", List.of(" number_mismatch: 15 vs 14 ")),
				new Item(current, expired, new BigDecimal("0.1"), "x", List.of())));

		assertThat(s.get(0).confidence()).isEqualByComparingTo("0.824").extracting(BigDecimal::scale).isEqualTo(3);
		assertThat(s.get(0).rationale()).isEqualTo("Matches.");
		assertThat(s.get(0).flags()).containsExactly("number_mismatch: 15 vs 14");
		assertThat(s.get(1).confidence().toPlainString()).isEqualTo("0.100");
		assertThat(s.get(1).flags()).isNull();
	}

	@Test
	void malformedInputIs400ForTheWholeRequest() {
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of())).isInstanceOf(InvalidInputException.class)
				.hasMessage("Field 'suggestions' must contain at least one suggestion.");
		assertThatThrownBy(() -> SuggestionRules.suggestions(Collections.nCopies(201, item(BigDecimal.ONE))))
				.hasMessage("A run has at most 200 suggestions; got 201.");
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(new Item(null, inForce, BigDecimal.ONE, "x", null))))
				.hasMessage("Field 'suggestions[0].requirementId' is required.");
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(new Item(current, null, BigDecimal.ONE, "x", null))))
				.hasMessage("Field 'suggestions[0].artifactId' is required.");
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(item(null))))
				.hasMessage("Field 'suggestions[0].confidence' is required.");
		assertThatCode(() -> SuggestionRules.suggestions(List.of(item(new BigDecimal("1.0004")))))
				.doesNotThrowAnyException();   // rounds to 1.000
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(item(new BigDecimal("1.0005")))))
				.hasMessage("Field 'suggestions[0].confidence' must be between 0 and 1; got 1.0005.");
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(item(new BigDecimal("-0.1")))))
				.hasMessageContaining("must be between 0 and 1");
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(new Item(current, inForce, BigDecimal.ONE, " ", null))))
				.hasMessage("Field 'suggestions[0].rationale' is required.");
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(new Item(current, inForce, BigDecimal.ONE,
				"r".repeat(1001), null)))).hasMessage("Field 'suggestions[0].rationale' has 1001 characters; the maximum is 1000.");
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(new Item(current, inForce, BigDecimal.ONE, "x",
				List.of("a", "b", "c", "d", "e", "f"))))).hasMessage("Field 'suggestions[0].flags' has 6 flags; the maximum is 5.");
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(new Item(current, inForce, BigDecimal.ONE, "x",
				List.of("ok", " "))))).hasMessage("Field 'suggestions[0].flags' must not contain blank flags.");
		assertThatThrownBy(() -> SuggestionRules.suggestions(List.of(new Item(current, inForce, BigDecimal.ONE, "x",
				List.of("f".repeat(201)))))).hasMessage("Field 'suggestions[0].flags' has a flag of 201 characters; the maximum is 200.");
		assertThatThrownBy(() -> SuggestionRules.model("model.name", " ")).hasMessage("Field 'model.name' is required.");
		assertThatThrownBy(() -> SuggestionRules.model("model.version", "v".repeat(101)))
				.hasMessage("Field 'model.version' has 101 characters; the maximum is 100.");
		assertThatThrownBy(() -> SuggestionRules.idempotencyKey("  ")).hasMessageContaining("idempotencyKey");
		assertThat(SuggestionRules.idempotencyKey(null)).isNull();
	}

	// ---------------- classification ----------------

	@Test
	void eachSkipReasonWithItsDetailsAndOtherwiseCreate() {
		List<Classified> result = SuggestionRules.classify(SuggestionRules.suggestions(List.of(
				new Item(current, inForce, BigDecimal.ONE, "new pair", null),                 // 0 create
				new Item(current, inForce, BigDecimal.ONE, "again", null),                    // 1 duplicate of 0
				new Item(UUID.randomUUID(), inForce, BigDecimal.ONE, "x", null),              // 2 unknown requirement
				new Item(current, UUID.randomUUID(), BigDecimal.ONE, "x", null),              // 3 unknown artifact
				new Item(current, realArtifact, BigDecimal.ONE, "x", null),                   // 4 real artifact
				new Item(old, inForce, BigDecimal.ONE, "x", null),                            // 5 old wording
				new Item(current, expired, BigDecimal.ONE, "x", null),                        // 6 expired version
				new Item(notApplicableRequirement, inForce, BigDecimal.ONE, "x", null),       // 7 not applicable
				new Item(current, taken, BigDecimal.ONE, "x", null))),                        // 8 pair exists
				facts(), TODAY, true);

		assertThat(result.get(0).skip()).isNull();
		assertThat(result.subList(1, 9)).extracting(c -> c.skip().reason()).containsExactly(
				SkipReason.duplicate_in_batch, SkipReason.requirement_not_found, SkipReason.artifact_not_found,
				SkipReason.synthetic_real_mix, SkipReason.requirement_superseded, SkipReason.artifact_expired,
				SkipReason.not_applicable, SkipReason.pair_exists);
		assertThat(result.get(1).skip().firstIndex()).isEqualTo(0);
		assertThat(result.get(5).skip().currentVersionId()).isEqualTo(newer);
		assertThat(result.get(6).skip().newestVersionId()).isEqualTo(inForce);
		assertThat(result.get(7).skip().decisionId()).isEqualTo(decision);
		assertThat(result.get(8).skip().existingMappingId()).isEqualTo(existingMapping);
		assertThat(result.get(8).skip().existingStatus()).isEqualTo(MappingStatus.rejected);
		assertThat(result).extracting(c -> c.suggestion().index()).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8);
	}

	@Test
	void theFirstReasonThatAppliesWinsAndExpiryIsByTheIndianDay() {
		// old wording AND expired AND an existing pair: superseded is reported
		Facts facts = facts();
		facts.existing().put(new Pair(old, expired), new Existing(UUID.randomUUID(), MappingStatus.pending));
		List<Classified> result = SuggestionRules.classify(SuggestionRules.suggestions(List.of(
				new Item(old, expired, BigDecimal.ONE, "x", null))), facts, TODAY, true);
		assertThat(result.getFirst().skip().reason()).isEqualTo(SkipReason.requirement_superseded);

		// expiration_date = today: expired; tomorrow: still in force
		assertThat(SuggestionRules.classify(SuggestionRules.suggestions(List.of(new Item(current, expired, BigDecimal.ONE, "x", null))),
				facts(), LocalDate.of(2026, 4, 1), true).getFirst().skip().reason()).isEqualTo(SkipReason.artifact_expired);
		assertThat(SuggestionRules.classify(SuggestionRules.suggestions(List.of(new Item(current, expired, BigDecimal.ONE, "x", null))),
				facts(), LocalDate.of(2026, 3, 31), true).getFirst().skip()).isNull();
	}

	@Test
	void aRealServiceAccountCantSuggestSyntheticPairs() {
		assertThat(SuggestionRules.classify(SuggestionRules.suggestions(List.of(new Item(current, inForce, BigDecimal.ONE, "x", null))),
				facts(), TODAY, false).getFirst().skip().reason()).isEqualTo(SkipReason.synthetic_real_mix);
	}

	private Facts facts() {
		Map<UUID, Requirement> requirements = new HashMap<>(Map.of(
				current, new Requirement(current, true, true, current),
				old, new Requirement(old, false, true, newer),
				notApplicableRequirement, new Requirement(notApplicableRequirement, true, true, notApplicableRequirement)));
		Map<UUID, Artifact> artifacts = new HashMap<>(Map.of(
				inForce, new Artifact(inForce, product, null, true, inForce),
				expired, new Artifact(expired, product, LocalDate.of(2026, 4, 1), true, inForce),
				realArtifact, new Artifact(realArtifact, product, null, false, realArtifact),
				taken, new Artifact(taken, product, null, true, taken)));
		return new Facts(requirements, artifacts,
				new HashMap<>(Map.of(new Pair(notApplicableRequirement, product), decision)),
				new HashMap<>(Map.of(new Pair(current, taken), new Existing(existingMapping, MappingStatus.rejected))));
	}

	private Item item(BigDecimal confidence) {
		return new Item(current, inForce, confidence, "x", null);
	}
}
