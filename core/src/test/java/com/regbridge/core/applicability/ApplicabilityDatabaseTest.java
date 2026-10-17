package com.regbridge.core.applicability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.coverage.CoverageCell;
import com.regbridge.core.coverage.CoverageService;
import com.regbridge.core.coverage.CoverageStatus;
import com.regbridge.core.coverage.CoverageSummary;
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
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applicability decisions end to end on the seeded test container: services, V5 triggers and
 * constraints, coverage_cells and the audit log. Every test is ROLLED BACK and works on pairs that
 * have no applicability decision in the seed (or reads the seed's own decisions without changing them).
 */
@SpringBootTest
@WithPostgres
@Transactional
class ApplicabilityDatabaseTest {

	private static final LocalDate LATER = LocalDate.of(2026, 10, 10);
	private static final PageRequest ALL = PageRequest.of(0, 100);

	@Autowired
	private ApplicabilityService service;

	@Autowired
	private ApplicabilityReadService reads;

	@Autowired
	private CoverageService coverage;

	@Autowired
	private JdbcTemplate jdbc;

	/** Safety nets run as the schema owner: they test the trigger or constraint, not a permission. */
	@Autowired
	private OwnerSql owner;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private UUID reviewerA;
	private UUID reviewerB;

	@BeforeEach
	void setUp() {
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
	}

	// ---------------- lifecycle ----------------

	@Test
	void proposeConfirmWithdrawConfirmTakesTheCellToNotApplicableAndBackWithTheRightActors() {
		Pair pair = freePair(false);
		CoverageCell before = cell(pair);
		assertThat(before.applicability()).isEqualTo("assumed");
		assertThat(before.applicabilityDecision()).isNull();

		// A proposes: under review, the cell keeps its mapping status
		ApplicabilityItem proposal = service.propose(reviewerA, pair.propose("  Not sold to this segment.  "));
		assertThat(proposal.status()).isEqualTo(ApplicabilityStatus.pending);
		assertThat(proposal.active()).isTrue();
		assertThat(proposal.reason()).isEqualTo("Not sold to this segment.");
		CoverageCell underReview = cell(pair);
		assertThat(underReview.applicability()).isEqualTo("under_review");
		assertThat(underReview.status()).isEqualTo(before.status());
		assertThat(underReview.applicabilityDecision().id()).isEqualTo(proposal.id());
		assertThat(underReview.applicabilityDecision().decidedBy()).isNull();

		// B confirms: not applicable wins; what it would otherwise be stays visible
		ApplicabilityItem confirmed = service.confirm(proposal.id(), reviewerB, null);
		assertThat(confirmed.status()).isEqualTo(ApplicabilityStatus.confirmed);
		assertThat(confirmed.reviewer().name()).isEqualTo("Synthetic Reviewer B");
		CoverageCell notApplicable = cell(pair);
		assertThat(notApplicable.status()).isEqualTo(CoverageStatus.not_applicable);
		assertThat(notApplicable.reason()).isNull();
		assertThat(notApplicable.statusIfApplicable()).isEqualTo(before.status());
		assertThat(notApplicable.reasonIfApplicable()).isEqualTo(before.reason());
		assertThat(notApplicable.applicability()).isEqualTo("not_applicable");
		assertThat(notApplicable.applicabilityDecision().decidedBy()).isEqualTo("Synthetic Reviewer B");
		assertThat(notApplicable.applicabilityDecision().reason()).isEqualTo("Not sold to this segment.");

		// A proposes a withdrawal: the decision keeps counting until someone else confirms it
		ApplicabilityItem withdrawal = service.withdraw(proposal.id(), reviewerA,
				new WithdrawApplicabilityRequest("Segment now in scope."));
		assertThat(withdrawal.kind()).isEqualTo(ApplicabilityKind.withdrawal);
		assertThat(withdrawal.supersedesId()).isEqualTo(proposal.id());
		assertThat(cell(pair).status()).isEqualTo(CoverageStatus.not_applicable);
		assertThat(reads.get(proposal.id()).withdrawal())
				.isEqualTo(new ApplicabilityItem.WithdrawalRef(withdrawal.id(), ApplicabilityStatus.pending));
		assertThatThrownBy(() -> service.confirm(withdrawal.id(), reviewerA, null))
				.isInstanceOf(ApplicabilityMakerCheckerException.class);

		service.confirm(withdrawal.id(), reviewerB, "Agreed.");
		CoverageCell after = cell(pair);
		assertThat(after.status()).isEqualTo(before.status());
		assertThat(after.applicability()).isEqualTo("assumed");
		ApplicabilityItem withdrawn = reads.get(proposal.id());
		assertThat(withdrawn.active()).isFalse();
		assertThat(withdrawn.status()).isEqualTo(ApplicabilityStatus.confirmed);   // history kept, never changed
		assertThat(withdrawn.withdrawal().status()).isEqualTo(ApplicabilityStatus.confirmed);

		// audit: who did what, from the audit log
		assertThat(reads.history(proposal.id()).events()).extracting(ApplicabilityHistory.Event::summary).containsExactly(
				"Proposed as not applicable by Synthetic Reviewer A: “Not sold to this segment.”",
				"Confirmed by Synthetic Reviewer B without a comment.");
		assertThat(reads.history(withdrawal.id()).events()).extracting(event -> event.actor().id())
				.containsExactly(reviewerA, reviewerB);
		assertThat(reads.history(withdrawal.id()).events().getFirst().summary())
				.isEqualTo("Withdrawal of decision " + proposal.id() + " proposed by Synthetic Reviewer A: “Segment now in scope.”");

		// after the withdrawal, the pair may be proposed again
		assertThat(service.propose(reviewerB, pair.propose("Reassessed.")).status()).isEqualTo(ApplicabilityStatus.pending);
	}

	@Test
	void onlyOneActiveDecisionPerPairButReProposalAfterRejectionIsAllowed() {
		Pair pair = freePair(false);
		ApplicabilityItem first = service.propose(reviewerA, pair.propose("First."));

		assertThatThrownBy(() -> service.propose(reviewerB, pair.propose("Second.")))
				.isInstanceOf(ApplicabilityDecisionExistsException.class)
				.hasMessageContaining("already has a pending not-applicable decision (" + first.id() + "); confirm or reject it first");

		service.reject(first.id(), reviewerB, "It does apply.");
		ApplicabilityItem again = service.propose(reviewerA, pair.propose("Second try, with evidence."));
		assertThat(again.id()).isNotEqualTo(first.id());
		assertThat(reads.get(first.id()).active()).isFalse();

		service.confirm(again.id(), reviewerB, null);
		assertThatThrownBy(() -> service.propose(reviewerB, pair.propose("Third.")))
				.isInstanceOf(ApplicabilityDecisionExistsException.class)
				.hasMessageContaining("confirmed not-applicable decision (" + again.id() + "); withdraw it first");
		assertThatThrownBy(() -> service.confirm(again.id(), reviewerA, null))
				.isInstanceOf(ApplicabilityAlreadyDecidedException.class);
	}

	@Test
	void decisionBelongsToOneRequirementVersionAndNewWordingIsAssumedToApply() {
		Pair pair = freePair(false);
		ApplicabilityItem decision = service.propose(reviewerA, pair.propose("Does not apply."));
		service.confirm(decision.id(), reviewerB, null);
		assertThat(cell(pair).status()).isEqualTo(CoverageStatus.not_applicable);

		UUID newVersion = newWording(pair.requirementId());

		Pair newPair = new Pair(newVersion, pair.productId());
		CoverageCell cell = cell(newPair);
		assertThat(cell.applicability()).isEqualTo("assumed");
		assertThat(cell.status()).isNotEqualTo(CoverageStatus.not_applicable);
		ApplicabilityItem old = reads.get(decision.id());
		assertThat(old.requirement().current()).isFalse();
		assertThat(old.active()).isFalse();
		assertThatThrownBy(() -> service.propose(reviewerA, pair.propose("Old wording.")))
				.isInstanceOf(ApplicabilityRequirementSupersededException.class)
				.hasMessageContaining("Assess the current version " + newVersion + " instead.");
	}

	@Test
	void pendingProposalOnWordingReplacedSinceCanOnlyBeRejected() {
		Pair pair = freePair(false);
		ApplicabilityItem proposal = service.propose(reviewerA, pair.propose("Does not apply."));
		newWording(pair.requirementId());

		assertThatThrownBy(() -> service.confirm(proposal.id(), reviewerB, null))
				.isInstanceOf(ApplicabilityRequirementSupersededException.class);
		assertThat(service.reject(proposal.id(), reviewerB, "Wording changed.").status())
				.isEqualTo(ApplicabilityStatus.rejected);
	}

	// ---------------- precedence and contradictions ----------------

	@Test
	void notApplicableWinsOverACoveredCellAndIsFlaggedAsAContradiction() {
		Pair pair = freePair(true);
		assertThat(cell(pair).status()).isEqualTo(CoverageStatus.covered);
		CoverageSummary before = coverage.summary(LATER, null, pair.productId());

		ApplicabilityItem decision = service.propose(reviewerA, pair.propose("Approved mapping was a mistake."));
		service.confirm(decision.id(), reviewerB, null);

		CoverageCell cell = cell(pair);
		assertThat(cell.status()).isEqualTo(CoverageStatus.not_applicable);
		assertThat(cell.statusIfApplicable()).isEqualTo(CoverageStatus.covered);
		assertThat(cell.hasApprovedMappings()).isTrue();
		assertThat(cell.coveringArtifacts()).isNotEmpty();
		CoverageSummary after = coverage.summary(LATER, null, pair.productId());
		assertThat(after.cells().covered()).isEqualTo(before.cells().covered() - 1);
		assertThat(after.cells().notApplicable()).isEqualTo(before.cells().notApplicable() + 1);
		assertThat(after.applicability().notApplicableWithApprovedMappings())
				.isEqualTo(before.applicability().notApplicableWithApprovedMappings() + 1);
		PageResponse<CoverageCell> contradictions = coverage.list(LATER, null, null, CoverageStatus.not_applicable, null,
				true, ALL);
		assertThat(contradictions.items()).anyMatch(c -> c.requirementId().equals(pair.requirementId())
				&& c.productId().equals(pair.productId()));
		assertThat(contradictions.items()).allMatch(CoverageCell::hasApprovedMappings);
	}

	@Test
	void requirementThatAppliesToNoListedProductIsCountedAsNotApplicableInTheRollUp() {
		Pair pair = freePair(false);
		CoverageSummary.Requirements before = coverage.summary(LATER, null, pair.productId()).requirements();

		ApplicabilityItem decision = service.propose(reviewerA, pair.propose("Does not apply."));
		service.confirm(decision.id(), reviewerB, null);

		CoverageSummary.Requirements after = coverage.summary(LATER, null, pair.productId()).requirements();
		assertThat(after.total()).isEqualTo(before.total());
		assertThat(after.notApplicable()).isEqualTo(before.notApplicable() + 1);
		assertThat(after.fullyCovered() + after.partlyCovered() + after.notCovered())
				.isEqualTo(before.fullyCovered() + before.partlyCovered() + before.notCovered() - 1);
	}

	@Test
	void underReviewIsCountedButDoesNotChangeTheStatusCounts() {
		Pair pair = freePair(false);
		CoverageSummary before = coverage.summary(LATER, null, null);

		service.propose(reviewerA, pair.propose("Does not apply."));

		CoverageSummary after = coverage.summary(LATER, null, null);
		assertThat(after.cells()).isEqualTo(before.cells());
		assertThat(after.applicability().underReview()).isEqualTo(before.applicability().underReview() + 1);
	}

	// ---------------- the seed's decisions, regardless of asOf ----------------

	@Test
	void seededDecisionsAreNotApplicableOnEveryAsOfDate() {
		List<Map<String, Object>> seeded = jdbc.queryForList("""
				select d.requirement_id, d.product_id, g.effective_date from applicability_decision d
				join requirement r on r.id = d.requirement_id join regulation g on g.id = r.regulation_id
				where d.is_synthetic and d.kind = 'not_applicable' and d.status = 'confirmed' and r.is_current
				  and not exists (select 1 from applicability_decision w where w.supersedes_id = d.id and w.status = 'confirmed')""");
		assertThat(seeded).isNotEmpty();

		for (Map<String, Object> row : seeded) {
			Pair pair = new Pair((UUID) row.get("requirement_id"), (UUID) row.get("product_id"));
			java.sql.Date effectiveDate = (java.sql.Date) row.get("effective_date");
			LocalDate effective = effectiveDate == null ? LATER : effectiveDate.toLocalDate();
			for (LocalDate day : new LocalDate[] {effective, LATER}) {
				CoverageCell cell = cell(pair, day);
				assertThat(cell.status()).as(pair + " on " + day).isEqualTo(CoverageStatus.not_applicable);
				assertThat(cell.applicabilityDecision().decidedBy()).startsWith("Synthetic Reviewer");
			}
		}
		assertThat(reads.list(new ApplicabilityQueries.Filter(null, null, null, null, true), ALL).totalItems())
				.isEqualTo(jdbc.queryForObject("""
						select count(*) from applicability_decision d join requirement r on r.id = d.requirement_id
						where d.kind = 'not_applicable' and d.status <> 'rejected' and r.is_current
						  and not exists (select 1 from applicability_decision w
						                  where w.supersedes_id = d.id and w.status = 'confirmed')""", Long.class));
	}

	// ---------------- statement counts ----------------

	@Test
	void listDetailAndHistoryRunAFixedNumberOfStatements() {
		Pair pair = freePair(false);
		ApplicabilityItem decision = service.propose(reviewerA, pair.propose("Does not apply."));
		service.confirm(decision.id(), reviewerB, null);
		service.withdraw(decision.id(), reviewerA, new WithdrawApplicabilityRequest("Back in scope."));
		entityManager.flush();
		entityManager.clear();
		StatementCounter counter = new StatementCounter(entityManagerFactory);

		Counted<PageResponse<ApplicabilityItem>> list = counter.count(() ->
				reads.list(new ApplicabilityQueries.Filter(null, null, null, null, null), ALL));
		Counted<PageResponse<ApplicabilityItem>> page = counter.count(() ->
				reads.list(new ApplicabilityQueries.Filter(null, null, null, null, null), PageRequest.of(0, 1)));
		Counted<ApplicabilityItem> detail = counter.count(() -> reads.get(decision.id()));
		Counted<ApplicabilityHistory> history = counter.count(() -> reads.history(decision.id()));

		assertThat(list.result().items()).hasSizeGreaterThanOrEqualTo(5).hasSizeLessThan(100);
		assertThat(list.statements()).isEqualTo(1);
		assertThat(page.statements()).isEqualTo(2);
		assertThat(detail.statements()).isEqualTo(1);
		assertThat(detail.result().withdrawal()).isNotNull();
		assertThat(history.statements()).isEqualTo(1);
		assertThat(history.result().events()).hasSize(2);
	}

	// ---------------- database safety nets (the service checks first; these prove the backstop) ----------------

	@Test
	void databaseRefusesASecondActiveDecisionForAPair() {
		Pair pair = freePair(false);
		insert(pair, "not_applicable", null, reviewerA);

		assertThatThrownBy(() -> insert(pair, "not_applicable", null, reviewerB))
				.isInstanceOf(DataAccessException.class).rootCause()
				.hasMessageContaining("already has an active applicability decision");
	}

	@Test
	void databaseRefusesSelfConfirmation() {
		UUID id = insert(freePair(false), "not_applicable", null, reviewerA);

		assertThatThrownBy(() -> owner.update("""
				update applicability_decision set status = 'confirmed', reviewer_id = ?, reviewed_at = now()
				where id = ?""", reviewerA, id))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("applicability_maker_checker");
	}

	@Test
	void databaseRefusesChangingTheReason() {
		UUID id = insert(freePair(false), "not_applicable", null, reviewerA);

		assertThatThrownBy(() -> owner.update("update applicability_decision set reason = 'edited' where id = ?", id))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("only the decision can change");
	}

	@Test
	void databaseRefusesWithdrawingAPendingDecision() {
		Pair pair = freePair(false);
		UUID pending = insert(pair, "not_applicable", null, reviewerA);

		assertThatThrownBy(() -> insert(pair, "withdrawal", pending, reviewerB))
				.isInstanceOf(DataAccessException.class).rootCause()
				.hasMessageContaining("must supersede a confirmed not_applicable decision");
	}

	// ---------------- helpers ----------------

	/** A current synthetic requirement x product without any applicability decision. */
	private record Pair(UUID requirementId, UUID productId) {
		ProposeApplicabilityRequest propose(String reason) {
			return new ProposeApplicabilityRequest(requirementId, productId, reason);
		}
	}

	/** @param covered true: a pair covered on LATER (approved mapping to an artifact version in force) */
	private Pair freePair(boolean covered) {
		Map<String, Object> row = jdbc.queryForMap("""
				select r.id as requirement_id, p.id as product_id
				from requirement r join regulation g on g.id = r.regulation_id
				join product p on p.is_synthetic
				where r.is_current and r.is_synthetic
				  and (g.effective_date is null or g.effective_date <= date '2026-10-10')
				  and (g.repealed_date is null or g.repealed_date > date '2026-10-10')
				  and not exists (select 1 from applicability_decision d where d.requirement_id = r.id and d.product_id = p.id)
				  and exists (select 1 from mapping m join artifact a on a.id = m.artifact_id
				              where m.requirement_id = r.id and a.product_id = p.id and m.status = 'approved'
				                and a.effective_date <= date '2026-10-10'
				                and (a.expiration_date is null or a.expiration_date > date '2026-10-10')) = ?
				order by r.section, p.code limit 1""", covered);
		return new Pair((UUID) row.get("requirement_id"), (UUID) row.get("product_id"));
	}

	private CoverageCell cell(Pair pair) {
		return cell(pair, LATER);
	}

	private CoverageCell cell(Pair pair, LocalDate asOf) {
		return coverage.list(asOf, null, pair.productId(), null, null, null, ALL).items().stream()
				.filter(c -> c.requirementId().equals(pair.requirementId()))
				.findFirst().orElseThrow(() -> new AssertionError("no cell for " + pair + " on " + asOf));
	}

	/**
	 * New wording for a requirement (rolled back): the old row stops being current, a new row supersedes it.
	 * Flush and clear around the SQL, so the services don't see a cached requirement that is still current.
	 */
	private UUID newWording(UUID requirementId) {
		entityManager.flush();
		jdbc.update("update requirement set is_current = false where id = ?", requirementId);
		entityManager.clear();
		return jdbc.queryForObject("""
				insert into requirement (regulation_id, section, verbatim_text, source, url, retrieval_date,
				                         supersedes_id, is_current, is_synthetic)
				select regulation_id, section, verbatim_text || ' (amended)', source, url, now(), id, true, is_synthetic
				from requirement where id = ?
				returning id""", UUID.class, requirementId);
	}

	/** Direct SQL insert, bypassing the service (to test the database's own rules). */
	private UUID insert(Pair pair, String kind, UUID supersedes, UUID createdBy) {
		return jdbc.queryForObject("""
				insert into applicability_decision (requirement_id, product_id, kind, supersedes_id, reason, created_by,
				                                    is_synthetic)
				values (?, ?, ?::applicability_kind, ?, 'Direct insert.', ?, true) returning id""",
				UUID.class, pair.requirementId(), pair.productId(), kind, supersedes, createdBy);
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
