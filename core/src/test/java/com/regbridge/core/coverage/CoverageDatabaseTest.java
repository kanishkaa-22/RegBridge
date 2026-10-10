package com.regbridge.core.coverage;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.WithPostgres;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coverage classification (coverage_cells, V4 + V5) through the service, on the seeded test container.
 * Every test is ROLLED BACK: the classification tests add their own mappings to one requirement x
 * SYN-CVP cell that has none in the seed. Totals are compared with live SQL counts.
 */
@SpringBootTest
@WithPostgres
@Transactional
class CoverageDatabaseTest {

	private static final PageRequest ALL = PageRequest.of(0, 100);
	/** CVP-W01 v1 ends and v2 starts on 2026-04-01 (start of FY 2026-27 in the seed). */
	private static final LocalDate BEFORE_REVISION = LocalDate.of(2026, 3, 31);
	private static final LocalDate REVISION_DAY = LocalDate.of(2026, 4, 1);
	private static final LocalDate LATER = LocalDate.of(2026, 10, 10);

	@Autowired
	private CoverageService coverage;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private UUID seeder;
	private UUID reviewerA;
	private UUID cvp;
	private UUID requirement;      // current, no mapping to any SYN-CVP artifact and no applicability decision in the seed
	private UUID alwaysInForce;    // a SYN-CVP artifact without expiration
	private UUID w01v1;
	private UUID w01v2;

	@BeforeEach
	void setUp() {
		seeder = jdbc.queryForObject("select id from app_user where email = 'seed-bot@regbridge.local'", UUID.class);
		reviewerA = jdbc.queryForObject("select id from app_user where email = 'reviewer.a@regbridge.local'", UUID.class);
		cvp = jdbc.queryForObject("select id from product where code = 'SYN-CVP'", UUID.class);
		requirement = jdbc.queryForObject("""
				select r.id from requirement r
				where r.is_current and r.is_synthetic and not exists (
				    select 1 from mapping m join artifact a on a.id = m.artifact_id
				    where m.requirement_id = r.id and a.product_id = ?)
				  and not exists (select 1 from applicability_decision d where d.requirement_id = r.id and d.product_id = ?)
				order by r.section, r.id limit 1""", UUID.class, cvp, cvp);
		alwaysInForce = jdbc.queryForObject("""
				select id from artifact where product_id = ? and expiration_date is null and artifact_code <> 'CVP-W01'
				order by artifact_code, version limit 1""", UUID.class, cvp);
		w01v1 = jdbc.queryForObject("select id from artifact where artifact_code = 'CVP-W01' and version = 1", UUID.class);
		w01v2 = jdbc.queryForObject("select id from artifact where artifact_code = 'CVP-W01' and version = 2", UUID.class);
		jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, seeder.toString());
	}

	// ---------------- classification of one cell ----------------

	@Test
	void noMappingsIsUncovered() {
		assertCell(LATER, CoverageStatus.uncovered, CoverageReason.no_mappings);
	}

	@Test
	void pendingMappingToAnInForceVersionIsPending() {
		map(alwaysInForce, "pending");

		assertCell(LATER, CoverageStatus.pending, null);
	}

	@Test
	void onlyRejectedIsUncoveredAndShowsTheLastRejection() {
		map(alwaysInForce, "rejected");

		CoverageCell cell = assertCell(LATER, CoverageStatus.uncovered, CoverageReason.all_rejected);
		assertThat(cell.lastRejection()).isNotNull();
		assertThat(cell.lastRejection().comment()).isEqualTo("Test: does not cover it.");
		assertThat(cell.lastRejection().artifact()).isEqualTo(label(alwaysInForce));
		assertThat(cell.applicability()).isEqualTo("assumed");
	}

	@Test
	void approvedMappingToAnInForceVersionIsCoveredAndWinsOverPending() {
		map(alwaysInForce, "approved");
		map(w01v2, "pending");

		CoverageCell cell = assertCell(LATER, CoverageStatus.covered, null);
		assertThat(cell.coveringArtifacts()).containsExactly(label(alwaysInForce));
		assertThat(cell.approvedInForce()).isEqualTo(1);
		assertThat(cell.pending()).isEqualTo(1);
	}

	@Test
	void asOfSwitchApprovedVersion2CoversOnlyFromItsStartDate() {
		map(w01v2, "approved");

		assertCell(BEFORE_REVISION, CoverageStatus.uncovered, CoverageReason.approved_version_not_in_force);
		assertThat(assertCell(REVISION_DAY, CoverageStatus.covered, null).coveringArtifacts())
				.containsExactly("CVP-W01 v2");
	}

	@Test
	void pendingMappingToAnExpiredVersionNoLongerCounts() {
		map(w01v1, "pending");

		assertCell(BEFORE_REVISION, CoverageStatus.pending, null);
		assertCell(LATER, CoverageStatus.uncovered, CoverageReason.only_expired_versions);
	}

	@Test
	void approvalOfSupersededWordingDoesNotCountForTheCurrentWording() {
		UUID current = jdbc.queryForObject("select id from requirement where supersedes_id is not null limit 1", UUID.class);
		UUID old = jdbc.queryForObject("select supersedes_id from requirement where id = ?", UUID.class, current);
		CoverageStatus before = cellOf(current, LATER).status();
		jdbc.update("""
				insert into mapping (requirement_id, artifact_id, status, origin, created_by, reviewer_id, reviewed_at, is_synthetic)
				values (?, ?, 'approved', 'manual', ?, ?, now(), true)""", old, alwaysInForce, seeder, reviewerA);

		assertThat(cellOf(current, LATER).status()).isEqualTo(before);
		assertThat(coverage.list(LATER, null, cvp, null, null, null, ALL).items())
				.noneMatch(cell -> cell.requirementId().equals(old));   // old wording has no cell at all
	}

	// ---------------- regulations by date ----------------

	@Test
	void regulationsNotYetInEffectAreLeftOutAndListedAsUpcoming() {
		LocalDate early = LocalDate.of(2025, 1, 1);

		CoverageSummary summary = coverage.summary(early, null, null);

		assertThat(coverage.list(early, null, null, null, null, null, ALL).totalItems()).isZero();
		assertThat(summary.cells().total()).isZero();
		assertThat(summary.upcomingRegulations().count()).isEqualTo(
				jdbc.queryForObject("select count(*) from regulation where effective_date > date '2025-01-01'", Integer.class));
		assertThat(summary.upcomingRegulations().items()).allSatisfy(item ->
				assertThat(item.effectiveDate()).isAfter(early));
		assertThat(coverage.summary(LATER, null, null).upcomingRegulations().count()).isEqualTo(
				jdbc.queryForObject("select count(*) from regulation where effective_date > date '2026-10-10'", Integer.class));
	}

	// ---------------- summary consistency (live counts) ----------------

	@Test
	void summaryAddsUpAndMatchesTheListOnBothSidesOfTheRevision() {
		for (LocalDate day : new LocalDate[] {BEFORE_REVISION, LATER}) {
			CoverageSummary summary = coverage.summary(day, null, null);
			long expectedCells = jdbc.queryForObject("""
					select count(*) from requirement r join regulation g on g.id = r.regulation_id
					join product p on p.is_synthetic = r.is_synthetic
					where r.is_current and (g.effective_date is null or g.effective_date <= ?)
					  and (g.repealed_date is null or g.repealed_date > ?)""", Long.class, day, day);

			assertThat(summary.cells().total()).as(day.toString()).isEqualTo(expectedCells)
					.isEqualTo(coverage.list(day, null, null, null, null, null, ALL).totalItems());
			assertThat(summary.cells().covered() + summary.cells().pending() + summary.cells().uncovered()
					+ summary.cells().notApplicable()).isEqualTo(expectedCells);
			assertThat(summary.byProduct().stream()
					.mapToLong(p -> p.covered() + p.pending() + p.uncovered() + p.notApplicable()).sum())
					.isEqualTo(expectedCells);
			assertThat(summary.byRegulation().stream()
					.mapToLong(g -> g.covered() + g.pending() + g.uncovered() + g.notApplicable()).sum())
					.isEqualTo(expectedCells);
			var reasons = summary.uncoveredByReason();
			assertThat(reasons.no_mappings() + reasons.all_rejected() + reasons.approved_version_not_in_force()
					+ reasons.only_expired_versions()).isEqualTo(summary.cells().uncovered());
			assertThat(summary.requirements().total()).isEqualTo(jdbc.queryForObject(
					"select count(*) from requirement r join regulation g on g.id = r.regulation_id where r.is_current "
							+ "and (g.effective_date is null or g.effective_date <= ?)", Long.class, day));
			assertThat(summary.syntheticCells()).isEqualTo(expectedCells);
			var requirements = summary.requirements();
			assertThat(requirements.fullyCovered() + requirements.partlyCovered() + requirements.notCovered()
					+ requirements.notApplicable()).isEqualTo(requirements.total());
			assertThat(summary.applicability().notApplicableWithApprovedMappings()).isEqualTo(coverage.list(day, null,
					null, CoverageStatus.not_applicable, null, true, ALL).totalItems());
			for (CoverageStatus status : CoverageStatus.values()) {
				assertThat(coverage.list(day, null, null, status, null, null, ALL).totalItems()).as(day + " " + status)
						.isEqualTo(switch (status) {
							case covered -> summary.cells().covered();
							case pending -> summary.cells().pending();
							case uncovered -> summary.cells().uncovered();
							case not_applicable -> summary.cells().notApplicable();
						});
			}
		}
	}

	@Test
	void productAndRegulationFiltersNarrowTheCells() {
		UUID regulation = jdbc.queryForObject("select regulation_id from requirement where id = ?", UUID.class, requirement);

		PageResponse<CoverageCell> page = coverage.list(LATER, regulation, cvp, null, null, null, ALL);

		assertThat(page.items()).isNotEmpty().allSatisfy(cell -> {
			assertThat(cell.productId()).isEqualTo(cvp);
			assertThat(cell.regulationId()).isEqualTo(regulation);
		});
		assertThat(coverage.summary(LATER, regulation, cvp).cells().total()).isEqualTo(page.totalItems());
	}

	// ---------------- statement counts ----------------

	@Test
	void summaryIsTwoStatementsAndListIsOneOrTwo() {
		StatementCounter counter = new StatementCounter(entityManagerFactory);

		Counted<CoverageSummary> summary = counter.count(() -> coverage.summary(LATER, null, null));
		Counted<CoverageSummary> filteredSummary = counter.count(() -> coverage.summary(LATER, null, cvp));
		Counted<PageResponse<CoverageCell>> partial = counter.count(() ->
				coverage.list(LATER, null, null, null, null, null, PageRequest.of(0, 5)));
		Counted<PageResponse<CoverageCell>> all = counter.count(() -> coverage.list(LATER, null, null, null, null, null, ALL));

		assertThat(summary.statements()).isEqualTo(2);
		assertThat(filteredSummary.statements()).isEqualTo(2);
		assertThat(partial.statements()).isEqualTo(2);
		assertThat(all.result().items().size()).isLessThan(100);
		assertThat(all.statements()).isEqualTo(1);
	}

	// ---------------- helpers ----------------

	private CoverageCell assertCell(LocalDate asOf, CoverageStatus status, CoverageReason reason) {
		CoverageCell cell = cellOf(requirement, asOf);
		assertThat(cell.status()).as("status on %s", asOf).isEqualTo(status);
		assertThat(cell.reason()).as("reason on %s", asOf).isEqualTo(reason);
		assertThat(cell.synthetic()).isTrue();
		return cell;
	}

	private CoverageCell cellOf(UUID requirementId, LocalDate asOf) {
		return coverage.list(asOf, null, cvp, null, null, null, ALL).items().stream()
				.filter(cell -> cell.requirementId().equals(requirementId))
				.findFirst().orElseThrow();
	}

	/** Own test data (rolled back): a manual mapping by the seeder, decided by Reviewer A if not pending. */
	private void map(UUID artifact, String status) {
		boolean decided = !status.equals("pending");
		jdbc.update("""
				insert into mapping (requirement_id, artifact_id, status, origin, created_by, reviewer_id, reviewed_at,
				                     comment, is_synthetic)
				values (?, ?, ?::mapping_status, 'manual', ?, ?, ?, ?, true)""",
				requirement, artifact, status, seeder, decided ? reviewerA : null,
				decided ? Timestamp.from(Instant.parse("2026-09-01T10:00:00Z")) : null,
				status.equals("rejected") ? "Test: does not cover it." : null);
	}

	private String label(UUID artifact) {
		return jdbc.queryForObject("select artifact_code || ' v' || version from artifact where id = ?", String.class,
				artifact);
	}
}
