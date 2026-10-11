package com.regbridge.core.impact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import com.regbridge.core.applicability.ApplicabilityDecisionExistsException;
import com.regbridge.core.applicability.ApplicabilityItem;
import com.regbridge.core.applicability.ApplicabilityMakerCheckerException;
import com.regbridge.core.applicability.ApplicabilityReadService;
import com.regbridge.core.applicability.ApplicabilityService;
import com.regbridge.core.applicability.CarryForwardApplicabilityRequest;
import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.mapping.CarryForwardRequest;
import com.regbridge.core.mapping.MakerCheckerException;
import com.regbridge.core.mapping.MappingAlreadyExistsException;
import com.regbridge.core.mapping.MappingCarryForwardService;
import com.regbridge.core.mapping.MappingDecisionService;
import com.regbridge.core.mapping.MappingHistoryService;
import com.regbridge.core.mapping.MappingOrigin;
import com.regbridge.core.mapping.MappingQueueItem;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.mapping.NotCarriableException;
import com.regbridge.core.mapping.NothingToCarryForwardException;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.WithPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Change impact and carry forward end to end on the seeded test container: services, change_impacts (V6),
 * the V6 links and the audit log. Every test is ROLLED BACK. Counts are compared with live SQL on the
 * same function and date; items are found by what the seed changed (11(3) wording, v2 artifacts).
 */
@SpringBootTest
@WithPostgres
@Transactional
class ImpactDatabaseTest {

	private static final PageRequest ALL = PageRequest.of(0, 100);
	private static final int WINDOW = 90;   // regbridge.impact.due-soon-days (default)

	@Autowired
	private ImpactService impacts;

	@Autowired
	private MappingCarryForwardService mappingCarryForward;

	@Autowired
	private MappingDecisionService decisions;

	@Autowired
	private MappingHistoryService mappingHistory;

	@Autowired
	private ApplicabilityService applicability;

	@Autowired
	private ApplicabilityReadService applicabilityReads;

	@Autowired
	private BusinessDate businessDate;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private LocalDate today;
	private UUID reviewerA;
	private UUID reviewerB;

	@BeforeEach
	void setUp() {
		today = businessDate.today();
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
	}

	// ---------------- the list and the summary against the function ----------------

	@Test
	void listShowsEveryItemOfTheFunctionWithTheSeedsChanges() {
		PageResponse<ImpactItem> page = impacts.list(null, null, null, null, null, ALL);

		List<UUID> live = jdbc.queryForList("select item_id from change_impacts(?, ?)", UUID.class, today, WINDOW);
		assertThat(page.totalItems()).isEqualTo(live.size());
		assertThat(page.items()).extracting(item -> item.source().id()).containsExactlyInAnyOrderElementsOf(live);

		// 11(3): the old wording's approval to ECP-W01 v1 -> current wording x ECP-W01 v2, with the word diff
		ImpactItem grievance = item(oldWordingSource("ECP-W01"));
		assertThat(grievance.type()).isEqualTo(ImpactType.requirement_superseded);
		assertThat(grievance.urgency()).isEqualTo(ImpactUrgency.overdue);
		assertThat(grievance.source().requirement().current()).isFalse();
		assertThat(grievance.target().requirement().section()).isEqualTo("Regulation 11(3)");
		assertThat(grievance.target().artifact().version()).isEqualTo(2);
		assertThat(grievance.wording().diff()).contains(new WordDiff.Segment(WordDiff.Op.delete, "fifteen"),
				new WordDiff.Segment(WordDiff.Op.insert, "fourteen"));
		assertThat(grievance.carryForward()).isEqualTo("/api/mappings/" + grievance.source().id() + "/carry-forward");

		// CVP-R01: v1 approved and v2 approved too -> one item, resolved, and no item for v2 (it is the newest)
		List<ImpactItem> rates = page.items().stream()
				.filter(i -> "CVP-R01".equals(i.source().artifact() == null ? null : i.source().artifact().code())).toList();
		assertThat(rates).singleElement().satisfies(i -> {
			assertThat(i.source().artifact().version()).isEqualTo(1);
			assertThat(i.state()).isEqualTo(ImpactState.resolved);
			assertThat(i.progress()).isEqualTo(ImpactProgress.approved);
			assertThat(i.newVersionDecision().mappingId()).isNotNull();
			assertThat(i.carryForward()).isNull();
		});
		assertThat(page.items()).allSatisfy(i -> assertThat(i.synthetic()).isTrue());
	}

	@Test
	void filtersMatchLiveCounts() {
		for (ImpactType type : ImpactType.values()) {
			assertThat(impacts.list(null, null, type, null, null, ALL).totalItems()).as(type.name())
					.isEqualTo(liveCount("impact_type = ?", type.name()));
		}
		for (ImpactState state : ImpactState.values()) {
			assertThat(impacts.list(null, null, null, state, null, ALL).totalItems()).as(state.name())
					.isEqualTo(liveCount("state = ?", state.name()));
		}
		for (ImpactUrgency urgency : ImpactUrgency.values()) {
			assertThat(impacts.list(null, null, null, null, urgency, ALL).totalItems()).as(urgency.name())
					.isEqualTo(liveCount("urgency = ?", urgency.name()));
		}
		UUID ecp = jdbc.queryForObject("select id from product where code = 'SYN-ECP'", UUID.class);
		UUID regulation = jdbc.queryForObject(
				"select regulation_id from requirement where section = 'Regulation 11(3)' and is_current", UUID.class);
		assertThat(impacts.list(null, ecp, null, null, null, ALL).items()).isNotEmpty()
				.allSatisfy(i -> assertThat(i.product().code()).isEqualTo("SYN-ECP"));
		assertThat(impacts.list(regulation, null, null, null, null, ALL).totalItems())
				.isEqualTo(liveCount("regulation_id = ?", regulation));
	}

	@Test
	void summaryAddsUpAndMatchesTheList() {
		ImpactSummary summary = impacts.summary(null, null);
		PageResponse<ImpactItem> all = impacts.list(null, null, null, null, null, ALL);

		assertThat(summary.asOf()).isEqualTo(today);
		assertThat(summary.dueSoonDays()).isEqualTo(WINDOW);
		assertThat(summary.total()).isEqualTo(all.totalItems()).isEqualTo(summary.open() + summary.resolved());
		assertThat(summary.open()).isEqualTo(count(all, i -> i.state() == ImpactState.open));
		assertThat(summary.byType().requirement_superseded().open() + summary.byType().artifact_new_version().open())
				.isEqualTo(summary.open());
		assertThat(summary.openByProgress().none() + summary.openByProgress().pending()).isEqualTo(summary.open());
		var urgency = summary.openByUrgency();
		assertThat(urgency.overdue() + urgency.due_soon() + urgency.upcoming() + urgency.no_end_date())
				.isEqualTo(summary.open());
		assertThat(summary.changes().supersededRequirementsWithItems()).isEqualTo(jdbc.queryForObject("""
				select count(distinct new_requirement_id) from change_impacts(?, ?)
				where impact_type = 'requirement_superseded'""", Long.class, today, WINDOW));
		// only families with an item: a newer version alone (e.g. CGL-W01 in the seed, never approved) doesn't count
		long familiesWithItems = jdbc.queryForObject("""
				select count(distinct (product_id, source_artifact_type, source_artifact_code)) from change_impacts(?, ?)
				where impact_type = 'artifact_new_version'""", Long.class, today, WINDOW);
		long familiesWithANewerVersion = jdbc.queryForObject("""
				select count(*) from (select 1 from artifact group by product_id, type, artifact_code
				                      having count(*) > 1) f""", Long.class);
		assertThat(summary.changes().artifactFamiliesWithItems()).isEqualTo(familiesWithItems)
				.isLessThan(familiesWithANewerVersion);
		assertThat(summary.synthetic()).isEqualTo(summary.total());
	}

	@Test
	void listIsOneOrTwoStatementsAndSummaryIsOne() {
		StatementCounter counter = new StatementCounter(entityManagerFactory);

		Counted<PageResponse<ImpactItem>> all = counter.count(() -> impacts.list(null, null, null, null, null, ALL));
		Counted<PageResponse<ImpactItem>> firstOfMany = counter.count(() ->
				impacts.list(null, null, null, null, null, PageRequest.of(0, 1)));
		Counted<ImpactSummary> summary = counter.count(() -> impacts.summary(null, null));

		assertThat(all.result().items().size()).isGreaterThan(1).isLessThan(100);
		assertThat(all.statements()).isEqualTo(1);
		assertThat(firstOfMany.statements()).isEqualTo(2);
		assertThat(summary.statements()).isEqualTo(1);
	}

	@Test
	void urgencyFollowsTheOldVersionsEndDateAndTheConfiguredWindow() {
		// CVP-R06 v1 expires on 2027-01-01, when v2 starts
		assertThat(urgencyOfCvpR06(LocalDate.of(2026, 10, 2), 90)).isEqualTo("upcoming");
		assertThat(urgencyOfCvpR06(LocalDate.of(2026, 10, 3), 90)).isEqualTo("due_soon");
		assertThat(urgencyOfCvpR06(LocalDate.of(2026, 10, 3), 30)).isEqualTo("upcoming");
		assertThat(urgencyOfCvpR06(LocalDate.of(2026, 12, 31), 0)).isEqualTo("upcoming");
		assertThat(urgencyOfCvpR06(LocalDate.of(2026, 12, 31), 1)).isEqualTo("due_soon");
		assertThat(urgencyOfCvpR06(LocalDate.of(2027, 1, 1), 90)).isEqualTo("overdue");
	}

	// ---------------- carry forward: mappings ----------------

	@Test
	void carryForwardGoesThroughMakerCheckerAndResolvesTheItem() {
		UUID source = oldWordingSource("ECP-W01");

		MappingQueueItem created = mappingCarryForward.carryForward(source, reviewerA,
				new CarryForwardRequest("The 04/2026 wording states 14 days and the escalation details."));

		assertThat(created.origin()).isEqualTo(MappingOrigin.carried_forward);
		assertThat(created.status()).isEqualTo(MappingStatus.pending);
		assertThat(created.carriedForwardFrom()).isEqualTo(source);
		assertThat(created.requirement().current()).isTrue();
		assertThat(created.artifact().code()).isEqualTo("ECP-W01");
		assertThat(created.artifact().version()).isEqualTo(2);
		ImpactItem pending = item(source);
		assertThat(pending.progress()).isEqualTo(ImpactProgress.pending);
		assertThat(pending.newVersionDecision()).isEqualTo(new ImpactItem.NewVersionDecision(created.id(), null, true));
		assertThat(pending.carryForward()).isNull();

		assertThatThrownBy(() -> decisions.approve(created.id(), reviewerA, null)).isInstanceOf(MakerCheckerException.class);
		decisions.approve(created.id(), reviewerB, null);

		ImpactItem resolved = item(source);
		assertThat(resolved.state()).isEqualTo(ImpactState.resolved);
		assertThat(resolved.progress()).isEqualTo(ImpactProgress.approved);
		assertThat(mappingHistory.history(created.id()).events()).extracting(e -> e.summary()).containsExactly(
				"Carried forward by Synthetic Reviewer A from mapping " + source
						+ " with note “The 04/2026 wording states 14 days and the escalation details.”",
				"Approved by Synthetic Reviewer B without a comment.");
		assertThatThrownBy(() -> mappingCarryForward.carryForward(source, reviewerB, null))
				.isInstanceOf(MappingAlreadyExistsException.class).hasMessageContaining(created.id().toString());
	}

	@Test
	void pendingSuggestionOnTheTargetBlocksCarryForwardWith409NamingIt() {
		UUID source = oldWordingSource("CVP-G02");
		UUID suggestion = jdbc.queryForObject("""
				select m.id from mapping m join requirement r on r.id = m.requirement_id join artifact a on a.id = m.artifact_id
				where r.section = 'Regulation 11(3)' and r.is_current and a.artifact_code = 'CVP-G02'""", UUID.class);
		assertThat(item(source).progress()).isEqualTo(ImpactProgress.pending);
		assertThat(item(source).newVersionDecision().mappingId()).isEqualTo(suggestion);

		assertThatThrownBy(() -> mappingCarryForward.carryForward(source, reviewerA, null))
				.isInstanceOf(MappingAlreadyExistsException.class).hasMessageContaining(suggestion.toString());
	}

	@Test
	void onlyAnApprovedMappingWithSomethingNewerCanBeCarriedForward() {
		UUID upToDate = jdbc.queryForObject("""
				select m.id from mapping m join requirement r on r.id = m.requirement_id join artifact a on a.id = m.artifact_id
				where m.status = 'approved' and r.is_current
				  and not exists (select 1 from artifact n where n.product_id = a.product_id and n.type = a.type
				                  and n.artifact_code = a.artifact_code and n.version > a.version)
				order by m.id limit 1""", UUID.class);
		UUID pending = jdbc.queryForObject("select id from mapping where status = 'pending' order by id limit 1", UUID.class);

		assertThatThrownBy(() -> mappingCarryForward.carryForward(upToDate, reviewerA, null))
				.isInstanceOf(NothingToCarryForwardException.class);
		assertThatThrownBy(() -> mappingCarryForward.carryForward(pending, reviewerA, null))
				.isInstanceOf(NotCarriableException.class);
	}

	// ---------------- carry forward: not-applicable decisions ----------------

	@Test
	void notApplicableOnOldWordingIsAnItemAndItsCarryForwardNeedsANewReasonAndMakerChecker() {
		UUID old = confirmedNotApplicableOnOldWording("SYN-CVP");
		ImpactItem item = item(old);
		assertThat(item.id()).isEqualTo("applicability:" + old);
		assertThat(item.progress()).isEqualTo(ImpactProgress.none);
		assertThat(item.carryForward()).isEqualTo("/api/applicability/" + old + "/carry-forward");

		assertThatThrownBy(() -> applicability.carryForward(old, reviewerB, new CarryForwardApplicabilityRequest(null)))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'reason' is required.");
		ApplicabilityItem carried = applicability.carryForward(old, reviewerB,
				new CarryForwardApplicabilityRequest("The 14-day wording is still about grievances; motor is out of scope."));
		assertThat(carried.carriedForwardFrom()).isEqualTo(old);
		assertThat(carried.requirement().current()).isTrue();
		assertThat(carried.reason()).isEqualTo("The 14-day wording is still about grievances; motor is out of scope.");
		assertThat(item(old).progress()).isEqualTo(ImpactProgress.pending);
		assertThatThrownBy(() -> applicability.carryForward(old, reviewerA, new CarryForwardApplicabilityRequest("Again.")))
				.isInstanceOf(ApplicabilityDecisionExistsException.class);

		assertThatThrownBy(() -> applicability.confirm(carried.id(), reviewerB, null))
				.isInstanceOf(ApplicabilityMakerCheckerException.class);
		applicability.confirm(carried.id(), reviewerA, null);

		assertThat(item(old).progress()).isEqualTo(ImpactProgress.not_applicable);
		assertThat(item(old).newVersionDecision().applicabilityDecisionId()).isEqualTo(carried.id());
		// not applicable wins: the CVP-G02 mapping item for the same requirement x product is resolved too
		assertThat(item(oldWordingSource("CVP-G02")).progress()).isEqualTo(ImpactProgress.not_applicable);
		assertThat(applicabilityReads.history(carried.id()).events().getFirst().summary())
				.isEqualTo("Carried forward as not applicable by Synthetic Reviewer B from decision " + old
						+ ": “The 14-day wording is still about grievances; motor is out of scope.”");
	}

	@Test
	void notApplicableOnTheCurrentWordingHasNothingToCarryForwardTo() {
		UUID current = jdbc.queryForObject("""
				select d.id from applicability_decision d join requirement r on r.id = d.requirement_id
				where r.is_current and d.kind = 'not_applicable' and d.status = 'confirmed'
				  and not exists (select 1 from applicability_decision w where w.supersedes_id = d.id and w.status = 'confirmed')
				order by d.id limit 1""",
				UUID.class);

		assertThatThrownBy(() -> applicability.carryForward(current, reviewerA, new CarryForwardApplicabilityRequest("x")))
				.isInstanceOf(NothingToCarryForwardException.class);
	}

	// ---------------- helpers ----------------

	private ImpactItem item(UUID sourceId) {
		entityManager.flush();
		return impacts.list(null, null, null, null, null, ALL).items().stream()
				.filter(i -> i.source().id().equals(sourceId)).findFirst()
				.orElseThrow(() -> new AssertionError("no impact item for " + sourceId));
	}

	/** The seed's approved mapping on the superseded 11(3) wording to this artifact code. */
	private UUID oldWordingSource(String artifactCode) {
		return jdbc.queryForObject("""
				select m.id from mapping m join requirement r on r.id = m.requirement_id join artifact a on a.id = m.artifact_id
				where r.section = 'Regulation 11(3)' and not r.is_current and m.status = 'approved'
				  and a.artifact_code = ?""", UUID.class, artifactCode);
	}

	/** Own test data (rolled back): A proposes, B confirms "not applicable" on the superseded 11(3) wording. */
	private UUID confirmedNotApplicableOnOldWording(String productCode) {
		jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, reviewerA.toString());
		UUID id = jdbc.queryForObject("""
				insert into applicability_decision (requirement_id, product_id, kind, reason, created_by, is_synthetic)
				select r.id, p.id, 'not_applicable', 'Old wording: test decision.', ?, true
				from requirement r, product p
				where r.section = 'Regulation 11(3)' and not r.is_current and p.code = ?
				returning id""", UUID.class, reviewerA, productCode);
		jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, reviewerB.toString());
		jdbc.update("update applicability_decision set status = 'confirmed', reviewer_id = ?, reviewed_at = now() where id = ?",
				reviewerB, id);
		return id;
	}

	private String urgencyOfCvpR06(LocalDate day, int window) {
		return jdbc.queryForObject("select urgency from change_impacts(?, ?) where source_artifact_code = 'CVP-R06'",
				String.class, day, window);
	}

	private long liveCount(String condition, Object value) {
		return jdbc.queryForObject("select count(*) from change_impacts(?, ?) where " + condition, Long.class,
				today, WINDOW, value);
	}

	private static long count(PageResponse<ImpactItem> page, Predicate<ImpactItem> test) {
		return page.items().stream().filter(test).count();
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
