package com.regbridge.core.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mapping history from audit_log, on the seeded test container. Every test is ROLLED BACK; tests that
 * need special audit rows (no actor, deleted mapping, old row shape) create them on their own rows.
 */
@SpringBootTest
@WithPostgres
@Transactional
class MappingHistoryDatabaseTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private MappingHistoryService history;

	@Autowired
	private ManualMappingService manual;

	@Autowired
	private MappingDecisionService decisions;

	@Autowired
	private JdbcTemplate jdbc;

	/** Safety nets run as the schema owner: they test the trigger or constraint, not a permission. */
	@Autowired
	private OwnerSql owner;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	@Autowired
	private EntityManager entityManager;

	private UUID reviewerA;
	private UUID reviewerB;
	private UUID seeder;
	private UUID requirement;
	private UUID artifact;

	@BeforeEach
	void setUp() {
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
		seeder = userId("seed-bot@regbridge.local");
		Map<String, Object> pair = jdbc.queryForMap("""
				select r.id as requirement_id, a.id as artifact_id
				from requirement r join artifact a on a.is_synthetic
				where r.is_current and r.is_synthetic
				  and (a.expiration_date is null or a.expiration_date > current_date)
				  and not exists (select 1 from mapping m where m.requirement_id = r.id and m.artifact_id = a.id)
				order by r.section, a.artifact_code, a.version limit 1""");
		requirement = (UUID) pair.get("requirement_id");
		artifact = (UUID) pair.get("artifact_id");
	}

	@Test
	void makerCheckerSequenceGivesExactlyTwoEventsInOrderWithTheRightActors() {
		MappingQueueItem created = manual.create(reviewerA, new CreateMappingRequest(requirement, artifact, "Covers it."));
		decisions.approve(created.id(), reviewerB, null);

		MappingHistory result = history.history(created.id());

		assertThat(result.events()).hasSize(2);
		MappingHistory.Event insert = result.events().get(0);
		MappingHistory.Event approval = result.events().get(1);
		assertThat(insert.action()).isEqualTo("INSERT");
		assertThat(insert.actor()).isEqualTo(new MappingHistory.Person(reviewerA, "Synthetic Reviewer A"));
		assertThat(insert.summary()).isEqualTo("Created by Synthetic Reviewer A (manual) with note “Covers it.”");
		assertThat(approval.action()).isEqualTo("UPDATE");
		assertThat(approval.actor()).isEqualTo(new MappingHistory.Person(reviewerB, "Synthetic Reviewer B"));
		assertThat(approval.summary()).isEqualTo("Approved by Synthetic Reviewer B without a comment.");
		assertThat(fields(approval)).containsExactly("reviewed_at", "reviewer_id", "status");
		assertThat(insert.auditId()).isLessThan(approval.auditId());

		MappingHistory.Current current = result.current();
		assertThat(current.status()).isEqualTo(MappingStatus.approved);
		assertThat(current.origin()).isEqualTo(MappingOrigin.manual);
		assertThat(current.createdBy()).isEqualTo(new MappingHistory.Person(reviewerA, "Synthetic Reviewer A"));
		assertThat(current.reviewer()).isEqualTo(new MappingHistory.Person(reviewerB, "Synthetic Reviewer B"));
		assertThat(current.note()).isEqualTo("Covers it.");
		assertThat(current.deleted()).isFalse();
		assertThat(current.lastAuditId()).isEqualTo(approval.auditId());
		assertThat(current.requirement().section()).isNotBlank();
		assertThat(current.artifact().code()).isNotBlank();
	}

	@Test
	void seedAiSuggestionShowsItsInsertByTheAiServiceWithRationaleFlagsAndModel() {
		// the seed's flagged suggestion: 11(3) current wording x CGL-G02 (V8)
		Map<String, Object> seed = jdbc.queryForMap("""
				select id, confidence::text as confidence, rationale from mapping
				where origin = 'ai_suggested' and status = 'pending' and flags is not null order by id limit 1""");
		UUID aiService = userId("ai-service@regbridge.local");

		MappingHistory result = history.history((UUID) seed.get("id"));

		assertThat(result.events()).singleElement().satisfies(event -> {
			assertThat(event.action()).isEqualTo("INSERT");
			assertThat(event.actor()).isEqualTo(new MappingHistory.Person(aiService, "Synthetic AI service"));
			assertThat(event.summary()).isEqualTo("Suggested by Synthetic AI service (AI, confidence "
					+ seed.get("confidence") + "): " + MappingHistoryService.quoted((String) seed.get("rationale"))
					+ " Flags: number_mismatch: 15 days vs 14 days.");
			// The confidence change carries the number exactly as stored (e.g. 0.880, not 0.88), as a number.
			JsonNode confidence = JSON.readTree(event.changes()).valueStream()
					.filter(change -> change.get("field").asString().equals("confidence")).findFirst().orElseThrow();
			assertThat(confidence.get("new").isNumber()).isTrue();
			assertThat(event.changes()).containsPattern("\"new\"\\s*:\\s*" + seed.get("confidence"));
		});
		assertThat(result.current().status()).isEqualTo(MappingStatus.pending);
		assertThat(result.current().confidence().toPlainString()).isEqualTo(seed.get("confidence"));
		assertThat(result.current().rationale()).isEqualTo(seed.get("rationale"));
		assertThat(result.current().flags()).containsExactly("number_mismatch: 15 days vs 14 days");
		assertThat(result.current().suggestion().model()).isEqualTo("synthetic-mapper");
		assertThat(result.current().suggestion().modelVersion()).isEqualTo("0.1");
	}

	@Test
	void rejectionShowsItsComment() {
		Map<String, Object> rejected = jdbc.queryForMap(
				"select id, comment from mapping where status = 'rejected' order by id limit 1");

		MappingHistory result = history.history((UUID) rejected.get("id"));

		MappingHistory.Event last = result.events().getLast();
		assertThat(last.summary()).startsWith("Rejected by ")
				.endsWith(": " + MappingHistoryService.quoted((String) rejected.get("comment")));
		assertThat(fields(last)).contains("comment", "status");
		assertThat(result.current().comment()).isEqualTo(rejected.get("comment"));
		assertThat(result.current().status()).isEqualTo(MappingStatus.rejected);
	}

	@Test
	void eventWithoutActorIsShownAsUnknownActor() {
		// No set_config in this transaction: the audit trigger records actor_id = null.
		UUID id = jdbc.queryForObject("""
				insert into mapping (requirement_id, artifact_id, status, origin, created_by, is_synthetic)
				values (?, ?, 'pending', 'manual', ?, true) returning id""", UUID.class, requirement, artifact, seeder);

		MappingHistory.Event insert = history.history(id).events().getFirst();

		assertThat(insert.actor()).isNull();
		assertThat(insert.summary()).isEqualTo(
				"Created by an unknown actor (manual) without a note. No actor was recorded (app.user_id was not set).");
	}

	@Test
	void deletedMappingIsStillAnsweredFromTheAuditLog() {
		MappingQueueItem created = manual.create(reviewerA, new CreateMappingRequest(requirement, artifact, null));
		owner.update("delete from mapping where id = ?", created.id());

		MappingHistory result = history.history(created.id());

		assertThat(result.events()).extracting(MappingHistory.Event::action).containsExactly("INSERT", "DELETE");
		assertThat(result.events().getLast().summary()).isEqualTo("Deleted by Synthetic Reviewer A.");
		assertThat(result.current().deleted()).isTrue();
		assertThat(result.current().status()).isEqualTo(MappingStatus.pending);   // state before the delete
		assertThat(result.current().createdBy().name()).isEqualTo("Synthetic Reviewer A");
	}

	@Test
	void oldRowShapeWithoutNoteKeyShowsNoFalseChangeAndAFormerUserIsNamedById() {
		// Audit rows written before V3 have no "note" key. Simulated with our own rows (rolled back).
		UUID mappingId = UUID.randomUUID();
		UUID formerUser = UUID.randomUUID();
		String before = "{\"id\": \"%s\", \"status\": \"pending\", \"origin\": \"ai_suggested\", \"confidence\": 0.700}"
				.formatted(mappingId);
		String after = "{\"id\": \"%s\", \"status\": \"approved\", \"origin\": \"ai_suggested\", \"confidence\": 0.700, \"note\": null}"
				.formatted(mappingId);
		jdbc.update("""
				insert into audit_log (table_name, row_pk, action, actor_id, old_data, new_data)
				values ('mapping', jsonb_build_object('id', ?::text), 'UPDATE', ?, ?::jsonb, ?::jsonb)""",
				mappingId.toString(), formerUser, before, after);

		MappingHistory.Event update = history.history(mappingId).events().getFirst();

		assertThat(fields(update)).containsExactly("status");
		assertThat(update.actor()).isEqualTo(new MappingHistory.Person(formerUser, null));
		assertThat(update.summary()).isEqualTo("Approved by user " + formerUser + " (no longer in app_user) without a comment.");
	}

	@Test
	void unknownMappingIs404() {
		UUID unknown = UUID.randomUUID();

		assertThatThrownBy(() -> history.history(unknown)).isInstanceOf(MappingNotFoundException.class)
				.hasMessage("No mapping with id " + unknown + ".");
	}

	@Test
	void statementCountIsFixedWhateverTheHistoryLength() {
		StatementCounter counter = new StatementCounter(entityManagerFactory);
		UUID oneEvent = jdbc.queryForObject(
				"select id from mapping where origin = 'ai_suggested' and status = 'pending' order by id limit 1", UUID.class);
		MappingQueueItem created = manual.create(reviewerA, new CreateMappingRequest(requirement, artifact, null));
		decisions.approve(created.id(), reviewerB, "ok");
		UUID twoEvents = created.id();
		entityManager.flush();
		entityManager.clear();

		Counted<MappingHistory> one = counter.count(() -> history.history(oneEvent));
		Counted<MappingHistory> two = counter.count(() -> history.history(twoEvents));
		owner.update("delete from mapping where id = ?", twoEvents);
		Counted<MappingHistory> three = counter.count(() -> history.history(twoEvents));
		Counted<Object> unknown = counter.count(() -> {
			assertThatThrownBy(() -> history.history(UUID.randomUUID())).isInstanceOf(MappingNotFoundException.class);
			return null;
		});

		assertThat(one.result().events()).hasSize(1);
		assertThat(two.result().events()).hasSize(2);
		assertThat(three.result().events()).hasSize(3);
		assertThat(one.statements()).isEqualTo(2);     // events + labels
		assertThat(two.statements()).isEqualTo(2);
		assertThat(three.statements()).isEqualTo(2);
		assertThat(unknown.statements()).isEqualTo(1); // events only, then 404
	}

	private static List<String> fields(MappingHistory.Event event) {
		JsonNode changes = JSON.readTree(event.changes());
		return changes.valueStream().map(change -> change.get("field").asString()).toList();
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
