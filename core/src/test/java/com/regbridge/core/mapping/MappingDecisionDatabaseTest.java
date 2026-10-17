package com.regbridge.core.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs the decision service against the seeded test container (PostgreSQL 18, V1 + V2).
 * It changes seed rows, so every test runs in a transaction that is ROLLED BACK at the end:
 * the shared seed stays as it was for the other test classes.
 */
@SpringBootTest
@WithPostgres
@Transactional
class MappingDecisionDatabaseTest {

	@Autowired
	private MappingDecisionService service;

	@Autowired
	private JdbcTemplate jdbc;

	/** Safety nets run as the schema owner: they test the trigger or constraint, not a permission. */
	@Autowired
	private OwnerSql owner;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private UUID reviewerA;
	private UUID reviewerB;
	private UUID pendingMapping;
	private long lastAuditIdBefore;

	@BeforeEach
	void pickTestData() {
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
		pendingMapping = jdbc.queryForObject("""
				select id from mapping where status = 'pending' and is_synthetic
				order by created_at, confidence desc, id limit 1""", UUID.class);
		lastAuditIdBefore = jdbc.queryForObject("select coalesce(max(id), 0) from audit_log", Long.class);
	}

	@Test
	void approveChangesTheRowAndTheAuditRowNamesTheReviewer() {
		service.approve(pendingMapping, reviewerA, "Covered.");

		Map<String, Object> row = jdbc.queryForMap(
				"select status::text as status, reviewer_id, reviewed_at, comment from mapping where id = ?",
				pendingMapping);
		assertThat(row).containsEntry("status", "approved")
				.containsEntry("reviewer_id", reviewerA)
				.containsEntry("comment", "Covered.");
		assertThat(row.get("reviewed_at")).isNotNull();

		List<Map<String, Object>> audit = auditRowsForPendingMapping();
		assertThat(audit).singleElement().satisfies(entry -> {
			assertThat(entry).containsEntry("action", "UPDATE")
					.containsEntry("actor_id", reviewerA)          // set_config('app.user_id', ..., true)
					.containsEntry("old_status", "pending")
					.containsEntry("new_status", "approved")
					.containsEntry("new_reviewer", reviewerA.toString());
		});

		// Only the decision columns changed (plus updated_at, set by its trigger).
		List<String> changed = jdbc.queryForList("""
				select n.key from audit_log a, jsonb_each(a.new_data) n
				where a.id > ? and a.table_name = 'mapping' and a.row_pk->>'id' = ?
				  and n.value is distinct from a.old_data -> n.key
				order by n.key""", String.class, lastAuditIdBefore, pendingMapping.toString());
		assertThat(changed).containsExactly("comment", "reviewed_at", "reviewer_id", "status", "updated_at");

		// The audit actor is a transaction-local setting.
		assertThat(jdbc.queryForObject("select current_setting('app.user_id', true)", String.class))
				.isEqualTo(reviewerA.toString());
	}

	@Test
	void secondDecisionIs409AndLeavesExactlyOneAuditUpdate() {
		service.approve(pendingMapping, reviewerA, null);

		assertThatThrownBy(() -> service.reject(pendingMapping, reviewerB, "Wrong artifact."))
				.isInstanceOfSatisfying(MappingAlreadyDecidedException.class, ex ->
						assertThat(ex.toProblemDetail().getProperties())
								.containsEntry("currentStatus", MappingStatus.approved)
								.containsEntry("reviewedBy", "Synthetic Reviewer A"));

		assertThat(jdbc.queryForObject("select status::text from mapping where id = ?", String.class, pendingMapping))
				.isEqualTo("approved");
		assertThat(auditRowsForPendingMapping()).hasSize(1);
	}

	@Test
	void concurrentDecisionWaitsForTheRowLockThenTimesOut() {
		// This test transaction decides the mapping and keeps its row lock (not committed yet).
		service.approve(pendingMapping, reviewerA, null);

		// A second, independent transaction (own connection) tries to decide the same mapping.
		TransactionTemplate second = new TransactionTemplate(transactionManager);
		second.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		long start = System.nanoTime();

		assertThatThrownBy(() -> second.executeWithoutResult(status ->
				service.reject(pendingMapping, reviewerB, "Wrong artifact.")))
				.isInstanceOf(PessimisticLockingFailureException.class);

		Duration waited = Duration.ofNanos(System.nanoTime() - start);
		assertThat(waited).isBetween(MappingDecisionService.LOCK_TIMEOUT.minusMillis(500), Duration.ofSeconds(10));
		assertThat(auditRowsForPendingMapping()).hasSize(1);
	}

	@Test
	void databaseRefusesRejectionWithoutComment() {
		// Bypasses the service on purpose: the CHECK constraint is the safety net.
		assertThatThrownBy(() -> owner.update(
				"update mapping set status = 'rejected', reviewer_id = ?, reviewed_at = now() where id = ?",
				reviewerA, pendingMapping))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void databaseRefusesChangingAnExistingDecision() {
		UUID approved = jdbc.queryForObject(
				"select id from mapping where status = 'approved' and is_synthetic limit 1", UUID.class);

		// Bypasses the service on purpose: the V2 trigger is the safety net.
		assertThatThrownBy(() -> owner.update(
				"update mapping set status = 'rejected', comment = 'changed my mind' where id = ?", approved))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("decision is final");
	}

	private List<Map<String, Object>> auditRowsForPendingMapping() {
		return jdbc.queryForList("""
				select action::text as action, actor_id,
				       old_data->>'status' as old_status, new_data->>'status' as new_status,
				       new_data->>'reviewer_id' as new_reviewer
				from audit_log
				where id > ? and table_name = 'mapping' and row_pk->>'id' = ?
				order by id""", lastAuditIdBefore, pendingMapping.toString());
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
