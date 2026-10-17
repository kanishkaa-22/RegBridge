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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manual mappings against the seeded test container (V1-V3). Every test is ROLLED BACK, so the
 * shared seed is unchanged; each creates its mapping on a (requirement, artifact) pair nobody uses.
 */
@SpringBootTest
@WithPostgres
@Transactional
class ManualMappingDatabaseTest {

	@Autowired
	private ManualMappingService manual;

	@Autowired
	private MappingDecisionService decisions;

	@Autowired
	private MappingQueueService queue;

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
	private UUID requirement;
	private UUID artifact;
	private long lastAuditIdBefore;

	@BeforeEach
	void pickTestData() {
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
		Map<String, Object> pair = jdbc.queryForMap("""
				select r.id as requirement_id, a.id as artifact_id
				from requirement r join artifact a on a.is_synthetic
				where r.is_current and r.is_synthetic
				  and (a.expiration_date is null or a.expiration_date > current_date)
				  and not exists (select 1 from mapping m where m.requirement_id = r.id and m.artifact_id = a.id)
				order by r.section, a.artifact_code, a.version limit 1""");
		requirement = (UUID) pair.get("requirement_id");
		artifact = (UUID) pair.get("artifact_id");
		lastAuditIdBefore = jdbc.queryForObject("select coalesce(max(id), 0) from audit_log", Long.class);
	}

	@Test
	void createsAPendingManualMappingAndTheAuditInsertNamesTheCreator() {
		MappingQueueItem created = manual.create(reviewerA,
				new CreateMappingRequest(requirement, artifact, "Wording covers it."));

		Map<String, Object> row = jdbc.queryForMap("""
				select status::text as status, origin::text as origin, created_by, note, reviewer_id, confidence
				from mapping where id = ?""", created.id());
		assertThat(row).containsEntry("status", "pending").containsEntry("origin", "manual")
				.containsEntry("created_by", reviewerA).containsEntry("note", "Wording covers it.");
		assertThat(row.get("reviewer_id")).isNull();
		assertThat(row.get("confidence")).isNull();

		List<Map<String, Object>> audit = auditRows(created.id());
		assertThat(audit).singleElement().satisfies(entry -> assertThat(entry)
				.containsEntry("action", "INSERT")
				.containsEntry("actor_id", reviewerA)
				.containsEntry("new_origin", "manual")
				.containsEntry("new_note", "Wording covers it."));

		MappingQueueItem fetched = queue.get(created.id());
		assertThat(fetched.createdByName()).isEqualTo("Synthetic Reviewer A");
		assertThat(fetched.note()).isEqualTo("Wording covers it.");
		assertThat(fetched.synthetic()).isTrue();
	}

	@Test
	void samePairAgainIs409NamingTheFirstMapping() {
		MappingQueueItem first = manual.create(reviewerA, new CreateMappingRequest(requirement, artifact, null));

		assertThatThrownBy(() -> manual.create(reviewerB, new CreateMappingRequest(requirement, artifact, null)))
				.isInstanceOfSatisfying(MappingAlreadyExistsException.class, ex ->
						assertThat(ex.toProblemDetail().getProperties())
								.containsEntry("existingMappingId", first.id())
								.containsEntry("existingStatus", MappingStatus.pending)
								.containsEntry("existingOrigin", MappingOrigin.manual));
		assertThat(auditRows(first.id())).hasSize(1);   // the skipped insert wrote no audit row
	}

	@Test
	void pairTheAiAlreadySuggestedIs409NamingTheSuggestion() {
		Map<String, Object> suggested = jdbc.queryForMap("""
				select m.id, m.requirement_id, m.artifact_id from mapping m join artifact a on a.id = m.artifact_id
				join requirement r on r.id = m.requirement_id
				where m.status = 'pending' and m.origin = 'ai_suggested' and r.is_current
				  and (a.expiration_date is null or a.expiration_date > current_date)
				order by m.id limit 1""");

		assertThatThrownBy(() -> manual.create(reviewerA, new CreateMappingRequest(
				(UUID) suggested.get("requirement_id"), (UUID) suggested.get("artifact_id"), null)))
				.isInstanceOfSatisfying(MappingAlreadyExistsException.class, ex ->
						assertThat(ex.toProblemDetail().getProperties())
								.containsEntry("existingMappingId", suggested.get("id"))
								.containsEntry("existingOrigin", MappingOrigin.ai_suggested));
	}

	@Test
	void makerCheckerCreatorCannotDecideButAnotherReviewerCan() {
		MappingQueueItem created = manual.create(reviewerA, new CreateMappingRequest(requirement, artifact, null));

		assertThatThrownBy(() -> decisions.approve(created.id(), reviewerA, null))
				.isInstanceOf(MakerCheckerException.class);
		assertThatThrownBy(() -> decisions.reject(created.id(), reviewerA, "changed my mind"))
				.isInstanceOf(MakerCheckerException.class);

		MappingQueueItem approved = decisions.approve(created.id(), reviewerB, "Checked.");

		assertThat(approved.status()).isEqualTo(MappingStatus.approved);
		assertThat(approved.reviewerName()).isEqualTo("Synthetic Reviewer B");
		assertThat(auditRows(created.id())).extracting(row -> row.get("action") + " by " + row.get("actor_id"))
				.containsExactly("INSERT by " + reviewerA, "UPDATE by " + reviewerB);
	}

	@Test
	void supersededRequirementAndExpiredArtifactAre422() {
		UUID oldWording = jdbc.queryForObject(
				"select supersedes_id from requirement where supersedes_id is not null limit 1", UUID.class);
		Map<String, Object> expired = jdbc.queryForMap("""
				select a.id, (select b.id from artifact b where b.product_id = a.product_id and b.type = a.type
				              and b.artifact_code = a.artifact_code and b.expiration_date is null) as in_force
				from artifact a where a.expiration_date <= current_date order by a.artifact_code limit 1""");

		assertThatThrownBy(() -> manual.create(reviewerA, new CreateMappingRequest(oldWording, artifact, null)))
				.isInstanceOf(RequirementSupersededException.class);
		assertThatThrownBy(() -> manual.create(reviewerA,
				new CreateMappingRequest(requirement, (UUID) expired.get("id"), null)))
				.isInstanceOfSatisfying(ArtifactExpiredException.class, ex ->
						assertThat(ex.toProblemDetail().getProperties()).containsEntry("inForceVersionId", expired.get("in_force")));
	}

	@Test
	void createIsAFixedNumberOfStatementsAndADuplicateOneMore() {
		StatementCounter counter = new StatementCounter(entityManagerFactory);

		Counted<MappingQueueItem> created = counter.count(() ->
				manual.create(reviewerA, new CreateMappingRequest(requirement, artifact, null)));
		entityManager.clear();   // a new request starts with an empty persistence context
		Counted<Object> duplicate = counter.count(() -> {
			assertThatThrownBy(() -> manual.create(reviewerB, new CreateMappingRequest(requirement, artifact, null)))
					.isInstanceOf(MappingAlreadyExistsException.class);
			return null;
		});

		// user, requirement, artifact, 2 x set_config, insert, read-back
		assertThat(created.statements()).isEqualTo(7);
		// same, without the read-back, plus the lookup of the existing mapping
		assertThat(duplicate.statements()).isEqualTo(7);
	}

	// ---------------- database safety nets (direct SQL, bypassing the service) ----------------

	@Test
	void databaseRefusesTheCreatorDecidingTheirOwnMapping() {
		MappingQueueItem created = manual.create(reviewerA, new CreateMappingRequest(requirement, artifact, null));

		assertThatThrownBy(() -> owner.update(
				"update mapping set status = 'approved', reviewer_id = created_by, reviewed_at = now() where id = ?",
				created.id()))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("mapping_maker_checker");
	}

	@Test
	void databaseRefusesAManualMappingWithoutCreator() {
		assertThatThrownBy(() -> owner.update("""
				insert into mapping (requirement_id, artifact_id, status, origin, is_synthetic)
				values (?, ?, 'pending', 'manual', true)""", requirement, artifact))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("mapping_manual_has_creator");
	}

	@Test
	void databaseRefusesChangingTheNote() {
		MappingQueueItem created = manual.create(reviewerA, new CreateMappingRequest(requirement, artifact, "first"));

		assertThatThrownBy(() -> owner.update("update mapping set note = 'edited' where id = ?", created.id()))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("note cannot be changed");
	}

	private List<Map<String, Object>> auditRows(UUID mappingId) {
		return jdbc.queryForList("""
				select action::text as action, actor_id, new_data->>'origin' as new_origin, new_data->>'note' as new_note
				from audit_log where id > ? and table_name = 'mapping' and row_pk->>'id' = ? order by id""",
				lastAuditIdBefore, mappingId.toString());
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
