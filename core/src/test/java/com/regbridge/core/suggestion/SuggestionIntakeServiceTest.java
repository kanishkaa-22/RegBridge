package com.regbridge.core.suggestion;

import static com.regbridge.core.TestEntities.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.suggestion.SubmitSuggestionsRequest.Item;
import com.regbridge.core.suggestion.SuggestionRunResult.SuggestionRunSummary;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.AppUserRepository;
import com.regbridge.core.user.NotAServiceAccountException;
import com.regbridge.core.user.ServiceAccess;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Service-layer unit tests of the intake: who, the order of writes, idempotent retries and lost races. */
@ExtendWith(MockitoExtension.class)
class SuggestionIntakeServiceTest {

	private static final Instant NOW = Instant.parse("2026-10-14T05:00:00Z");
	private static final SubmitSuggestionsRequest.Model MODEL = new SubmitSuggestionsRequest.Model("synthetic-mapper", "0.2");

	@Mock
	private AppUserRepository userRepository;

	@Mock
	private SuggestionQueries queries;

	@Mock
	private TransactionSettings transactionSettings;

	private final AppUser service = user("Synthetic AI service", UserRole.service, true, true);
	private final UUID requirement = UUID.randomUUID();
	private final UUID artifact = UUID.randomUUID();
	private final UUID product = UUID.randomUUID();
	private final UUID run = UUID.randomUUID();

	private SuggestionIntakeService intake;

	@BeforeEach
	void setUp() {
		intake = new SuggestionIntakeService(new ServiceAccess(userRepository), queries, transactionSettings,
				new BusinessDate(Clock.fixed(NOW, ZoneOffset.UTC)));
	}

	@Test
	void malformedRequestIs400AndNothingRuns() {
		assertThatThrownBy(() -> intake.submit(service.getId(), null))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'model' is required.");
		assertThatThrownBy(() -> intake.submit(service.getId(), new SubmitSuggestionsRequest(
				new SubmitSuggestionsRequest.Model(" ", "1"), null, List.of(item())))).hasMessage("Field 'model.name' is required.");
		assertThatThrownBy(() -> intake.submit(service.getId(), new SubmitSuggestionsRequest(MODEL, null, null)))
				.hasMessage("Field 'suggestions' must contain at least one suggestion.");
		verifyNoInteractions(userRepository, queries, transactionSettings);
	}

	@Test
	void reviewersAndInactiveServiceAccountsAreRefusedBeforeAnyLookup() {
		AppUser reviewer = user("Synthetic Reviewer A", UserRole.reviewer, true, true);
		AppUser inactive = user("Old AI service", UserRole.service, false, true);
		when(userRepository.findById(reviewer.getId())).thenReturn(Optional.of(reviewer));
		when(userRepository.findById(inactive.getId())).thenReturn(Optional.of(inactive));

		assertThatThrownBy(() -> intake.submit(reviewer.getId(), request(null)))
				.isInstanceOf(NotAServiceAccountException.class)
				.hasMessage("User 'Synthetic Reviewer A' has role 'reviewer'; only a service account can submit suggestions.");
		assertThatThrownBy(() -> intake.submit(inactive.getId(), request(null)))
				.isInstanceOf(NotAServiceAccountException.class).hasMessageContaining("is inactive");
		verifyNoInteractions(queries, transactionSettings);
	}

	@Test
	void aKnownIdempotencyKeyReturnsTheOriginalRunAndWritesNothing() {
		givenService();
		SuggestionRunSummary original = summary();
		when(queries.runByKey(service.getId(), "key-1")).thenReturn(Optional.of(run));
		when(queries.summary(run)).thenReturn(Optional.of(original));

		SuggestionRunResult result = intake.submit(service.getId(), request("  key-1 "));

		assertThat(result.replayed()).isTrue();
		assertThat(result.items()).isNull();
		assertThat(result.run()).isSameAs(original);
		verify(queries, never()).insertRun(any(), any(), any(), any(), anyBoolean());
		verifyNoInteractions(transactionSettings);
	}

	@Test
	void writesAsTheServiceAccountThenRecordsTheCountsWithEverySkipReason() {
		givenService();
		givenFacts();
		when(queries.insertRun(service.getId(), "synthetic-mapper", "0.2", null, true)).thenReturn(Optional.of(run));
		UUID mapping = UUID.randomUUID();
		when(queries.insertSuggestions(eq(run), eq(service.getId()), eq(true), any()))
				.thenReturn(List.of(new SuggestionQueries.PairMapping(requirement, artifact, mapping, MappingStatus.pending)));
		when(queries.summary(run)).thenReturn(Optional.of(summary()));

		SuggestionRunResult result = intake.submit(service.getId(), new SubmitSuggestionsRequest(MODEL, null,
				List.of(item(), item())));   // the second is a duplicate

		assertThat(result.items()).extracting(SuggestionRunResult.ItemResult::result).containsExactly("created", "skipped");
		assertThat(result.items().getFirst().mappingId()).isEqualTo(mapping);
		InOrder order = inOrder(transactionSettings, queries);
		order.verify(transactionSettings).auditActor(service.getId());
		order.verify(transactionSettings).lockTimeout(SuggestionIntakeService.LOCK_TIMEOUT);
		order.verify(queries).insertRun(any(), any(), any(), any(), anyBoolean());
		order.verify(queries).insertSuggestions(any(), any(), anyBoolean(), any());
		order.verify(queries).recordCounts(run, 2, 1, 1, Map.of("duplicate_in_batch", 1L));
	}

	@Test
	void aPairTakenByAConcurrentRunIsReportedAsPairExistsNamingTheWinner() {
		givenService();
		givenFacts();
		UUID winner = UUID.randomUUID();
		when(queries.insertRun(any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.of(run));
		when(queries.insertSuggestions(any(), any(), anyBoolean(), any())).thenReturn(List.of());   // lost the race
		when(queries.winners(any())).thenReturn(Map.of(new SuggestionRules.Pair(requirement, artifact),
				new SuggestionRules.Existing(winner, MappingStatus.pending)));
		when(queries.summary(run)).thenReturn(Optional.of(summary()));

		SuggestionRunResult result = intake.submit(service.getId(), request(null));

		assertThat(result.items()).singleElement().satisfies(r -> {
			assertThat(r.reason()).isEqualTo(SkipReason.pair_exists);
			assertThat(r.existingMappingId()).isEqualTo(winner);
		});
		verify(queries).recordCounts(run, 1, 0, 1, Map.of("pair_exists", 1L));
	}

	@Test
	void aConcurrentRetryWithTheSameKeyGetsTheRunThatWon() {
		givenService();
		givenFacts();
		when(queries.runByKey(service.getId(), "key-2")).thenReturn(Optional.empty()).thenReturn(Optional.of(run));
		when(queries.insertRun(any(), any(), any(), eq("key-2"), anyBoolean())).thenReturn(Optional.empty());
		when(queries.summary(run)).thenReturn(Optional.of(summary()));

		SuggestionRunResult result = intake.submit(service.getId(), request("key-2"));

		assertThat(result.replayed()).isTrue();
		verify(queries, never()).insertSuggestions(any(), any(), anyBoolean(), any());
		verify(queries, never()).recordCounts(any(), anyInt(), anyInt(), anyInt(), anyMap());
	}

	private void givenService() {
		when(userRepository.findById(service.getId())).thenReturn(Optional.of(service));
	}

	private void givenFacts() {
		when(queries.requirements(any())).thenReturn(Map.of(requirement,
				new SuggestionRules.Requirement(requirement, true, true, requirement)));
		when(queries.artifacts(any(), any())).thenReturn(Map.of(artifact,
				new SuggestionRules.Artifact(artifact, product, null, true, artifact)));
		when(queries.notApplicable(any())).thenReturn(Map.of());
		when(queries.existingMappings(any())).thenReturn(Map.of());
	}

	private SubmitSuggestionsRequest request(String key) {
		return new SubmitSuggestionsRequest(MODEL, key, List.of(item()));
	}

	private Item item() {
		return new Item(requirement, artifact, new BigDecimal("0.75"), "Matches.", null);
	}

	private SuggestionRunSummary summary() {
		return new SuggestionRunSummary(run, "synthetic-mapper", "0.2", null,
				new SuggestionRunResult.Person(service.getId(), service.getDisplayName()), NOW,
				new SuggestionRunResult.Counts(1, 1, 0), Map.of(), new SuggestionRunResult.Decided(1, 0, 0), true);
	}
}
