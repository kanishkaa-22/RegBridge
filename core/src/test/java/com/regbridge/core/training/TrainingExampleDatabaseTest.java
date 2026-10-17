package com.regbridge.core.training;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.regbridge.core.applicability.ApplicabilityItem;
import com.regbridge.core.applicability.ApplicabilityService;
import com.regbridge.core.applicability.WithdrawApplicabilityRequest;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.mapping.MappingOrigin;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.WithPostgres;
import com.regbridge.core.user.NotAServiceAccountException;
import com.regbridge.core.user.UserNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Training examples on the seeded test container: only decided mappings, the exact texts they were decided on
 * (old wordings and old versions included), requirement families, filters, access and statement counts.
 * Every test is ROLLED BACK; counts are live.
 */
@SpringBootTest
@WithPostgres
@Transactional
class TrainingExampleDatabaseTest {

	private static final PageRequest ALL = PageRequest.of(0, 100);

	@Autowired
	private TrainingExampleService service;

	@Autowired
	private ApplicabilityService applicability;

	@Autowired
	private JdbcTemplate jdbc;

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
	void everyDecidedMappingComesBackWithTheTextsItWasDecidedOnAndNoPendingOne() {
		PageResponse<TrainingExample> page = service.mappings(aiService, null, null, ALL);

		assertThat(page.totalItems()).isEqualTo(count("select count(*) from mapping where status <> 'pending'"));
		assertThat(page.items()).extracting(TrainingExample::status)
				.containsOnly(MappingStatus.approved, MappingStatus.rejected)
				.contains(MappingStatus.approved, MappingStatus.rejected);
		assertThat(page.items()).allSatisfy(e -> {
			Map<String, Object> db = jdbc.queryForMap("""
					select m.reviewed_at, r.verbatim_text, a.body, a.attributes::text as attributes, a.version
					from mapping m join requirement r on r.id = m.requirement_id join artifact a on a.id = m.artifact_id
					where m.id = ?""", e.mappingId());
			assertThat(e.decidedAt()).isEqualTo(((java.sql.Timestamp) db.get("reviewed_at")).toInstant());
			assertThat(e.requirement().verbatimText()).isEqualTo(db.get("verbatim_text"));   // verbatim, unchanged
			assertThat(e.artifact().body()).isEqualTo(db.get("body"));
			assertThat(e.artifact().attributes()).isEqualTo(db.get("attributes"));
			assertThat(e.artifact().version()).isEqualTo(db.get("version"));
			assertThat(e.artifact().lineOfBusiness()).isNotBlank();
			assertThat(e.synthetic()).isTrue();
		});
		// decisions on superseded wording and on older artifact versions are kept (the seed's stale approvals)
		assertThat(page.items()).anySatisfy(e -> assertThat(e.requirement().current()).isFalse());
		assertThat(page.items()).anySatisfy(e -> assertThat(e.artifact().expirationDate()).isNotNull());
		// a rejection carries its reason; an AI suggestion its run and model version
		assertThat(page.items()).filteredOn(e -> e.status() == MappingStatus.rejected)
				.allSatisfy(e -> assertThat(e.comment()).isNotBlank());
		assertThat(page.items()).filteredOn(e -> e.origin() == MappingOrigin.ai_suggested).isNotEmpty()
				.allSatisfy(e -> assertThat(e.suggestion().modelVersion()).isNotBlank());
		assertThat(page.sort()).containsExactly("decidedAt,asc", "id,asc");
		assertThat(page.items()).extracting(TrainingExample::decidedAt).isSorted();
	}

	@Test
	void everyWordingOfARequirementHasTheFamilyIdOfItsFirstWording() {
		UUID oldWording = jdbc.queryForObject("select id from requirement where not is_current and supersedes_id is null limit 1", UUID.class);
		UUID newWording = jdbc.queryForObject("select id from requirement where supersedes_id = ?", UUID.class, oldWording);
		// give the current wording a decided mapping, so both wordings appear (rolled back)
		UUID artifact = jdbc.queryForObject("""
				select a.id from artifact a where a.expiration_date is null and not exists (
				    select 1 from mapping m where m.requirement_id = ? and m.artifact_id = a.id)
				order by a.artifact_code, a.version limit 1""", UUID.class, newWording);
		jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, reviewerB.toString());
		jdbc.update("""
				insert into mapping (requirement_id, artifact_id, status, origin, created_by, reviewer_id, reviewed_at,
				                     comment, is_synthetic)
				values (?, ?, 'rejected', 'manual', ?, ?, now(), 'Different topic.', true)""",
				newWording, artifact, reviewerA, reviewerB);

		List<TrainingExample> items = service.mappings(aiService, null, null, ALL).items();

		assertThat(items).filteredOn(e -> e.requirement().id().equals(oldWording)).isNotEmpty()
				.allSatisfy(e -> assertThat(e.requirement().familyId()).isEqualTo(oldWording));
		assertThat(items).filteredOn(e -> e.requirement().id().equals(newWording)).isNotEmpty()
				.allSatisfy(e -> assertThat(e.requirement().familyId()).isEqualTo(oldWording));
		// a requirement that was never reworded is its own family
		assertThat(items).filteredOn(e -> e.requirement().current()
						&& count("select count(*) from requirement where supersedes_id is not null and id = '"
								+ e.requirement().id() + "'") == 0)
				.allSatisfy(e -> assertThat(e.requirement().familyId()).isEqualTo(e.requirement().id()));
	}

	@Test
	void statusAndDecidedAfterFilterAndPendingIsRefused() {
		Instant cut = jdbc.queryForObject("""
				select min(reviewed_at) from mapping where status <> 'pending'""", java.sql.Timestamp.class).toInstant();

		PageResponse<TrainingExample> approved = service.mappings(aiService, MappingStatus.approved, null, ALL);
		PageResponse<TrainingExample> later = service.mappings(aiService, null, cut, ALL);

		assertThat(approved.totalItems()).isEqualTo(count("select count(*) from mapping where status = 'approved'"));
		assertThat(approved.items()).extracting(TrainingExample::status).containsOnly(MappingStatus.approved);
		assertThat(later.totalItems()).isEqualTo(count(
				"select count(*) from mapping where status <> 'pending' and reviewed_at > '" + cut + "'::timestamptz"));
		assertThat(later.items()).allSatisfy(e -> assertThat(e.decidedAt()).isAfter(cut));
		assertThatThrownBy(() -> service.mappings(aiService, MappingStatus.pending, null, ALL))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("approved or rejected");
		assertThatThrownBy(() -> service.mappings(aiService, null, null, PageRequest.of(0, 20, Sort.by("confidence"))))
				.isInstanceOf(InvalidInputException.class).hasMessage("Sort 'confidence' is not allowed; use one of: decidedAt.");
	}

	@Test
	void onlyAnActiveServiceAccountMayRead() {
		assertThatThrownBy(() -> service.mappings(reviewerA, null, null, ALL))
				.isInstanceOf(NotAServiceAccountException.class)
				.hasMessageContaining("only a service account can read training examples");
		assertThatThrownBy(() -> service.notApplicable(reviewerA, null, ALL))
				.isInstanceOf(NotAServiceAccountException.class);
		assertThatThrownBy(() -> service.mappings(UUID.randomUUID(), null, null, ALL))
				.isInstanceOf(UserNotFoundException.class);

		jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, userId("seed-bot@regbridge.local").toString());
		jdbc.update("update app_user set is_active = false where id = ?", aiService);
		entityManager.clear();
		assertThatThrownBy(() -> service.mappings(aiService, null, null, ALL))
				.isInstanceOf(NotAServiceAccountException.class).hasMessageContaining("is inactive and cannot read training examples");
	}

	@Test
	void notApplicableListsConfirmedDecisionsAndMarksAWithdrawnOne() {
		PageResponse<NotApplicableExample> before = service.notApplicable(aiService, null, ALL);

		assertThat(before.totalItems()).isEqualTo(count(
				"select count(*) from applicability_decision where kind = 'not_applicable' and status = 'confirmed'"));
		assertThat(before.items()).isNotEmpty().allSatisfy(e -> {
			assertThat(e.reason()).isNotBlank();
			// live state: other test classes may have committed withdrawals of their own decisions
			assertThat(e.withdrawn()).isEqualTo(count("""
					select count(*) from applicability_decision
					where supersedes_id = '%s' and kind = 'withdrawal' and status = 'confirmed'""".formatted(e.decisionId())) > 0);
			assertThat(e.product().lineOfBusiness()).isNotBlank();
			assertThat(e.requirement().verbatimText()).isNotBlank();
			assertThat(e.requirement().familyId()).isNotNull();
			assertThat(e.synthetic()).isTrue();
		});

		// a seed decision (not withdrawn, current wording) is withdrawn in this rolled-back test
		UUID decision = before.items().stream()
				.filter(e -> !e.withdrawn() && e.requirement().current() && e.reason().startsWith("Regulation 6(1)"))
				.findFirst().orElseThrow().decisionId();
		ApplicabilityItem withdrawal = applicability.withdraw(decision, reviewerA,
				new WithdrawApplicabilityRequest("The product now includes the excluded cover."));
		List<NotApplicableExample> pendingWithdrawal = service.notApplicable(aiService, null, ALL).items();
		applicability.confirm(withdrawal.id(), reviewerB, null);
		List<NotApplicableExample> after = service.notApplicable(aiService, null, ALL).items();

		assertThat(pendingWithdrawal).filteredOn(e -> e.decisionId().equals(decision))
				.singleElement().satisfies(e -> assertThat(e.withdrawn()).isFalse());   // only a confirmed one counts
		assertThat(after).filteredOn(e -> e.decisionId().equals(decision))
				.singleElement().satisfies(e -> assertThat(e.withdrawn()).isTrue());
		assertThat(after).extracting(NotApplicableExample::decisionId).doesNotContain(withdrawal.id());
	}

	@Test
	void aPageIsAFixedNumberOfStatementsWhateverItsSize() {
		StatementCounter counter = new StatementCounter(entityManagerFactory);
		entityManager.flush();
		entityManager.clear();
		Counted<PageResponse<TrainingExample>> small = counter.count(() -> service.mappings(aiService, null, null, PageRequest.of(0, 2)));
		entityManager.clear();   // the service account isn't cached between measurements
		Counted<PageResponse<TrainingExample>> all = counter.count(() -> service.mappings(aiService, null, null, ALL));
		entityManager.clear();
		Counted<PageResponse<NotApplicableExample>> naSmall = counter.count(() -> service.notApplicable(aiService, null, PageRequest.of(0, 1)));
		entityManager.clear();
		Counted<PageResponse<NotApplicableExample>> naAll = counter.count(() -> service.notApplicable(aiService, null, ALL));

		assertThat(small.result().items()).hasSize(2);
		assertThat(all.result().items()).hasSizeGreaterThan(2);
		// user + page + count when the page doesn't show the total; user + page when it does
		assertThat(small.statements()).isEqualTo(3);
		assertThat(all.statements()).isEqualTo(2);
		assertThat(naSmall.statements()).isEqualTo(3);
		assertThat(naAll.statements()).isEqualTo(2);

		Set<UUID> seen = new HashSet<>();
		long total = small.result().totalItems();
		for (int p = 0; p * 2 < total; p++) {
			service.mappings(aiService, null, null, PageRequest.of(p, 2)).items()
					.forEach(e -> assertThat(seen.add(e.mappingId())).as("duplicate %s", e.mappingId()).isTrue());
		}
		assertThat(seen).hasSize((int) total);
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}

	private long count(String sql) {
		return jdbc.queryForObject(sql, Long.class);
	}
}
