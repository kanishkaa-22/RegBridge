package com.regbridge.core.suggestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.applicability.ApplicabilityService;
import com.regbridge.core.applicability.ProposeApplicabilityRequest;
import com.regbridge.core.imports.DocumentService;
import com.regbridge.core.mapping.CreateMappingRequest;
import com.regbridge.core.mapping.ManualMappingService;
import com.regbridge.core.mapping.MappingDecisionService;
import com.regbridge.core.mapping.MappingQueueItem;
import com.regbridge.core.mapping.MappingQueueService;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.suggestion.SubmitSuggestionsRequest.Item;
import com.regbridge.core.suggestion.SuggestionRunResult.ItemResult;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import com.regbridge.core.user.NotAServiceAccountException;
import com.regbridge.core.user.NotAllowedToReviewException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Suggestion intake end to end on the seeded test container: the service account, every skip reason on seed
 * data, idempotency, the DTOs, V8's safety nets and statement counts. Every test is ROLLED BACK.
 */
@SpringBootTest
@WithPostgres
@Transactional
class SuggestionDatabaseTest {

	private static final SubmitSuggestionsRequest.Model MODEL = new SubmitSuggestionsRequest.Model("synthetic-mapper", "0.2");

	@Autowired
	private SuggestionIntakeService intake;

	@Autowired
	private SuggestionReadService reads;

	@Autowired
	private MappingQueueService queue;

	@Autowired
	private MappingDecisionService decisions;

	@Autowired
	private ManualMappingService manual;

	@Autowired
	private ApplicabilityService applicability;

	@Autowired
	private DocumentService documents;

	@Autowired
	private JdbcTemplate jdbc;

	/** Safety nets run as the schema owner: they test the trigger or constraint, not a permission. */
	@Autowired
	private OwnerSql owner;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private UUID aiService;
	private UUID reviewerA;
	private UUID reviewerB;

	@BeforeEach
	void setUp() {
		aiService = userId("ai-service@regbridge.local");
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
	}

	@Test
	void aRunCreatesPendingTraceableSuggestionsAndSkipsEveryOtherCaseWithAReason() {
		List<Map<String, Object>> free = freePairs(1);
		UUID newReq = (UUID) free.getFirst().get("requirement_id");
		UUID newArt = (UUID) free.getFirst().get("artifact_id");
		Map<String, Object> existing = jdbc.queryForMap("select id, requirement_id, artifact_id from mapping where status = 'pending' order by id limit 1");
		UUID oldWording = jdbc.queryForObject("select id from requirement where not is_current limit 1", UUID.class);
		UUID currentWording = jdbc.queryForObject("select id from requirement where supersedes_id = ?", UUID.class, oldWording);
		UUID expired = jdbc.queryForObject("select id from artifact where artifact_code = 'CVP-W01' and version = 1", UUID.class);
		UUID newestW01 = jdbc.queryForObject("select id from artifact where artifact_code = 'CVP-W01' and version = 2", UUID.class);
		UUID freeLook = jdbc.queryForObject("select id from requirement where section = 'Regulation 6(1)'", UUID.class);
		UUID cvpC01 = jdbc.queryForObject("select id from artifact where artifact_code = 'CVP-C01'", UUID.class);
		UUID naDecision = jdbc.queryForObject("""
				select d.id from applicability_decision d join product p on p.id = d.product_id
				where d.requirement_id = ? and p.code = 'SYN-CVP' and d.status = 'confirmed'""", UUID.class, freeLook);

		SuggestionRunResult result = intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null, List.of(
				new Item(newReq, newArt, new BigDecimal("0.8234"), "  The artifact states the rule.  ",
						List.of("number_mismatch: 15 days vs 14 days")),
				new Item(newReq, newArt, BigDecimal.ONE, "Same pair again.", null),
				new Item(UUID.randomUUID(), newArt, BigDecimal.ONE, "x", null),
				new Item(newReq, UUID.randomUUID(), BigDecimal.ONE, "x", null),
				new Item(oldWording, newArt, BigDecimal.ONE, "x", null),
				new Item(newReq, expired, BigDecimal.ONE, "x", null),
				new Item(freeLook, cvpC01, BigDecimal.ONE, "x", null),
				new Item((UUID) existing.get("requirement_id"), (UUID) existing.get("artifact_id"), BigDecimal.ONE, "x", null))));

		List<ItemResult> items = result.items();
		assertThat(result.replayed()).isFalse();
		assertThat(items).extracting(ItemResult::result).containsExactly(
				"created", "skipped", "skipped", "skipped", "skipped", "skipped", "skipped", "skipped");
		assertThat(items.subList(1, 8)).extracting(ItemResult::reason).containsExactly(SkipReason.duplicate_in_batch,
				SkipReason.requirement_not_found, SkipReason.artifact_not_found, SkipReason.requirement_superseded,
				SkipReason.artifact_expired, SkipReason.not_applicable, SkipReason.pair_exists);
		assertThat(items.get(4).currentVersionId()).isEqualTo(currentWording);
		assertThat(items.get(5).newestVersionId()).isEqualTo(newestW01);
		assertThat(items.get(6).decisionId()).isEqualTo(naDecision);
		assertThat(items.get(7).existingMappingId()).isEqualTo(existing.get("id"));
		assertThat(items.get(0).confidence()).isEqualByComparingTo("0.823");

		// the run: counts, reasons, who and which model
		assertThat(result.run().counts()).isEqualTo(new SuggestionRunResult.Counts(8, 1, 7));
		assertThat(result.run().skippedByReason()).containsEntry("duplicate_in_batch", 1L).containsEntry("pair_exists", 1L)
				.hasSize(7);
		assertThat(result.run().createdBy().name()).isEqualTo("Synthetic AI service");
		assertThat(result.run().decided()).isEqualTo(new SuggestionRunResult.Decided(1, 0, 0));

		// the mapping: pending AI suggestion of this run, by the service account, rationale and flags as sent
		UUID created = items.getFirst().mappingId();
		assertThat(jdbc.queryForMap("""
				select status::text, origin::text, created_by, suggestion_run_id, rationale, confidence::text,
				       array_to_string(flags, '|') as flags
				from mapping where id = ?""", created))
				.containsEntry("status", "pending").containsEntry("origin", "ai_suggested")
				.containsEntry("created_by", aiService).containsEntry("suggestion_run_id", result.run().id())
				.containsEntry("rationale", "The artifact states the rule.").containsEntry("confidence", "0.823")
				.containsEntry("flags", "number_mismatch: 15 days vs 14 days");
		MappingQueueItem item = queue.get(created);
		assertThat(item.rationale()).isEqualTo("The artifact states the rule.");
		assertThat(item.flags()).containsExactly("number_mismatch: 15 days vs 14 days");
		assertThat(item.suggestion()).isEqualTo(new MappingQueueItem.SuggestionRef(result.run().id(), "synthetic-mapper", "0.2"));
		assertThat(item.createdByName()).isEqualTo("Synthetic AI service");
		assertThat(reads.get(result.run().id()).mappings()).singleElement().satisfies(m -> {
			assertThat(m.id()).isEqualTo(created);
			assertThat(m.flags()).containsExactly("number_mismatch: 15 days vs 14 days");
		});
		assertThat(jdbc.queryForObject("""
				select actor_id from audit_log where table_name = 'mapping' and row_pk = jsonb_build_object('id', ?::text)""",
				UUID.class, created.toString())).isEqualTo(aiService);
	}

	@Test
	void reSubmissionSkipsEveryPairAndAnIdempotentRetryReturnsTheOriginalRunWithoutWriting() {
		List<Item> suggestions = suggestionsFor(freePairs(3));
		SuggestionRunResult first = intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, "retry-key", suggestions));
		assertThat(first.run().counts()).isEqualTo(new SuggestionRunResult.Counts(3, 3, 0));

		SuggestionRunResult again = intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null, suggestions));
		assertThat(again.run().id()).isNotEqualTo(first.run().id());
		assertThat(again.items()).extracting(ItemResult::reason).containsOnly(SkipReason.pair_exists);
		assertThat(again.items()).extracting(ItemResult::existingMappingId)
				.containsExactlyElementsOf(first.items().stream().map(ItemResult::mappingId).toList());

		long runs = jdbc.queryForObject("select count(*) from suggestion_run", Long.class);
		long mappings = jdbc.queryForObject("select count(*) from mapping", Long.class);
		SuggestionRunResult retry = intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, "retry-key", suggestions));

		assertThat(retry.replayed()).isTrue();
		assertThat(retry.items()).isNull();
		assertThat(retry.run()).isEqualTo(first.run());
		assertThat(jdbc.queryForObject("select count(*) from suggestion_run", Long.class)).isEqualTo(runs);
		assertThat(jdbc.queryForObject("select count(*) from mapping", Long.class)).isEqualTo(mappings);
	}

	@Test
	void onlyAnActiveServiceAccountSubmitsAndItCanDoNothingElse() {
		List<Item> one = suggestionsFor(freePairs(1));
		assertThatThrownBy(() -> intake.submit(reviewerA, new SubmitSuggestionsRequest(MODEL, null, one)))
				.isInstanceOf(NotAServiceAccountException.class).hasMessageContaining("has role 'reviewer'");

		UUID created = intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null, one)).items().getFirst().mappingId();
		assertThatThrownBy(() -> decisions.approve(created, aiService, null)).isInstanceOf(NotAllowedToReviewException.class)
				.hasMessageContaining("has role 'service'");
		assertThatThrownBy(() -> decisions.reject(created, aiService, "No.")).isInstanceOf(NotAllowedToReviewException.class);
		Map<String, Object> free = freePairs(1).getFirst();
		assertThatThrownBy(() -> manual.create(aiService, new CreateMappingRequest((UUID) free.get("requirement_id"),
				(UUID) free.get("artifact_id"), null))).isInstanceOf(NotAllowedToReviewException.class);
		UUID product = jdbc.queryForObject("select id from product where code = 'SYN-CGL'", UUID.class);
		assertThatThrownBy(() -> applicability.propose(aiService, new ProposeApplicabilityRequest(
				(UUID) free.get("requirement_id"), product, "x"))).isInstanceOf(NotAllowedToReviewException.class);
		assertThatThrownBy(() -> documents.upload(aiService, new DocumentService.Upload(
				"[FICTITIOUS] x".getBytes(StandardCharsets.UTF_8), "a.txt", "https://regulator.example.invalid/a", null)))
				.isInstanceOf(NotAllowedToReviewException.class);
		// a human reviewer decides the suggestion as usual
		assertThat(decisions.approve(created, reviewerB, null).status()).isEqualTo(MappingStatus.approved);

		jdbc.update("update app_user set is_active = false where id = ?", aiService);
		entityManager.clear();
		assertThatThrownBy(() -> intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null, one)))
				.isInstanceOf(NotAServiceAccountException.class).hasMessageContaining("is inactive");
	}

	@Test
	void aRealServiceAccountCantSuggestSyntheticPairs() {
		UUID realService = jdbc.queryForObject("""
				insert into app_user (email, display_name, role, is_synthetic) values (?, 'Test real AI service', 'service', false)
				returning id""", UUID.class, "real-ai." + UUID.randomUUID() + "@test.invalid");

		SuggestionRunResult result = intake.submit(realService, new SubmitSuggestionsRequest(MODEL, null, suggestionsFor(freePairs(1))));

		assertThat(result.items()).singleElement().extracting(ItemResult::reason).isEqualTo(SkipReason.synthetic_real_mix);
		assertThat(result.run().synthetic()).isFalse();
	}

	@Test
	void intakeCostsTheSameStatementsForOneOrThirtySuggestionsAndReadsAreFixed() {
		List<Map<String, Object>> free = freePairs(31);
		entityManager.flush();
		entityManager.clear();
		StatementCounter counter = new StatementCounter(entityManagerFactory);

		Counted<SuggestionRunResult> one = counter.count(() ->
				intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null, suggestionsFor(free.subList(0, 1)))));
		entityManager.flush();
		entityManager.clear();   // so both runs start alike (the service account isn't cached)
		Counted<SuggestionRunResult> thirty = counter.count(() ->
				intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null, suggestionsFor(free.subList(1, 31)))));
		entityManager.flush();
		entityManager.clear();
		Counted<SuggestionRunDetail> detail = counter.count(() -> reads.get(thirty.result().run().id()));
		Counted<Object> list = counter.count(() -> reads.list(null, null, PageRequest.of(0, 100)));
		Counted<MappingQueueItem> queueItem = counter.count(() -> queue.get(thirty.result().items().getFirst().mappingId()));

		assertThat(thirty.result().run().counts().created()).isEqualTo(30);
		assertThat(thirty.statements()).isEqualTo(one.statements());
		assertThat(detail.statements()).isEqualTo(2);
		assertThat(list.statements()).isEqualTo(1);
		assertThat(queueItem.statements()).isEqualTo(1);
	}

	// ---------------- V8 safety nets ----------------

	@Test
	void databaseRefusesTheServiceAccountAsReviewer() {
		UUID pending = jdbc.queryForObject("select id from mapping where status = 'pending' order by id limit 1", UUID.class);
		assertThatThrownBy(() -> owner.update("update mapping set status = 'approved', reviewer_id = ?, reviewed_at = now() where id = ?",
				aiService, pending)).isInstanceOf(DataAccessException.class).rootCause()
				.hasMessageContaining("a service account can't be reviewer_id");
	}

	@Test
	void databaseRefusesChangingTheRationaleOrFlags() {
		UUID flagged = jdbc.queryForObject("select id from mapping where flags is not null order by id limit 1", UUID.class);
		assertThatThrownBy(() -> owner.update("update mapping set flags = null where id = ?", flagged))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("cannot be changed after insert");
	}

	// ---------------- helpers ----------------

	/** Current synthetic requirements x non-expired synthetic artifacts with no mapping and no confirmed not-applicable. */
	private List<Map<String, Object>> freePairs(int n) {
		return jdbc.queryForList("""
				select r.id as requirement_id, a.id as artifact_id
				from requirement r join artifact a on a.is_synthetic
				where r.is_current and r.is_synthetic
				  and (a.expiration_date is null or a.expiration_date > current_date)
				  and not exists (select 1 from mapping m where m.requirement_id = r.id and m.artifact_id = a.id)
				  and not exists (select 1 from applicability_decision d where d.requirement_id = r.id
				                  and d.product_id = a.product_id and d.kind = 'not_applicable')
				order by r.section, a.artifact_code, a.version limit ?""", n);
	}

	private static List<Item> suggestionsFor(List<Map<String, Object>> pairs) {
		List<Item> items = new ArrayList<>();
		for (Map<String, Object> p : pairs) {
			items.add(new Item((UUID) p.get("requirement_id"), (UUID) p.get("artifact_id"), new BigDecimal("0.5"),
					"[FICTITIOUS] test rationale", null));
		}
		return items;
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
