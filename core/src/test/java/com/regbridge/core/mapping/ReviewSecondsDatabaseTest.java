package com.regbridge.core.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * The review time a browser sends with a decision (V10): stored when plausible, unknown otherwise, never in the way
 * of the decision; old clients without it decide as before; fixed once decided. Every test is ROLLED BACK.
 */
@SpringBootTest
@WithPostgres
@Transactional
class ReviewSecondsDatabaseTest {

	@Autowired
	private MappingDecisionService service;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private OwnerSql owner;

	private UUID reviewerB;
	private List<UUID> pending;

	@BeforeEach
	void setUp() {
		reviewerB = jdbc.queryForObject("select id from app_user where email = 'reviewer.b@regbridge.local'", UUID.class);
		// AI suggestions (created by the service account), so Reviewer B may decide them
		pending = jdbc.queryForList("""
				select m.id from mapping m join app_user u on u.id = m.created_by
				where m.status = 'pending' and u.role = 'service' order by m.id limit 6""", UUID.class);
		assertThat(pending).hasSize(6);
	}

	@Test
	void aPlausibleReviewTimeIsStoredWithTheDecision() {
		service.approve(pending.get(0), reviewerB, null, 95);
		service.reject(pending.get(1), reviewerB, "Conflicts with the requirement.", 3600);
		assertThat(reviewSeconds(pending.get(0))).isEqualTo(95);
		assertThat(reviewSeconds(pending.get(1))).isEqualTo(3600);
	}

	@Test
	void anImplausibleReviewTimeIsUnknownAndTheDecisionStillHappens() {
		service.approve(pending.get(0), reviewerB, null, 0);
		service.approve(pending.get(1), reviewerB, null, -5);
		service.approve(pending.get(2), reviewerB, null, 3601);   // over an hour: a tab left open
		for (UUID id : pending.subList(0, 3)) {
			assertThat(status(id)).isEqualTo("approved");
			assertThat(reviewSeconds(id)).isNull();
		}
	}

	@Test
	void oldClientsWithoutTheFieldDecideAsBefore() {
		MappingQueueItem approved = service.approve(pending.get(0), reviewerB, "Complies.");
		MappingQueueItem rejected = service.reject(pending.get(1), reviewerB, "Doesn't comply.");
		assertThat(approved.status()).isEqualTo(MappingStatus.approved);
		assertThat(rejected.status()).isEqualTo(MappingStatus.rejected);
		assertThat(reviewSeconds(pending.get(0))).isNull();
		assertThat(reviewSeconds(pending.get(1))).isNull();
	}

	@Test
	void thePlausibilityRule() {
		assertThat(MappingDecisionService.plausible(null)).isNull();
		assertThat(MappingDecisionService.plausible(0)).isNull();
		assertThat(MappingDecisionService.plausible(1)).isEqualTo(1);
		assertThat(MappingDecisionService.plausible(3600)).isEqualTo(3600);
		assertThat(MappingDecisionService.plausible(3601)).isNull();
	}

	@Test
	void databaseRefusesAReviewTimeAddedOrChangedAfterTheDecision() {
		service.approve(pending.get(0), reviewerB, null, 95);
		service.approve(pending.get(1), reviewerB, null, null);
		// Bypasses the service on purpose: the V10 trigger is the safety net.
		assertThatThrownBy(() -> owner.update("update mapping set review_seconds = 30 where id = ?", pending.get(0)))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("only by the update that decides");
		assertThatThrownBy(() -> owner.update("update mapping set review_seconds = 30 where id = ?", pending.get(1)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void databaseRefusesAReviewTimeOnAPendingMappingOrOutOfRange() {
		assertThatThrownBy(() -> owner.update("update mapping set review_seconds = 30 where id = ?", pending.get(0)))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> owner.update("""
				update mapping set status = 'approved', reviewer_id = ?, reviewed_at = now(), review_seconds = 3601
				where id = ?""", reviewerB, pending.get(1)))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("mapping_review_seconds_range");
	}

	private Integer reviewSeconds(UUID id) {
		return jdbc.queryForObject("select review_seconds from mapping where id = ?", Integer.class, id);
	}

	private String status(UUID id) {
		return jdbc.queryForObject("select status::text from mapping where id = ?", String.class, id);
	}
}
