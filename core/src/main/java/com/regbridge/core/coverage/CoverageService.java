package com.regbridge.core.coverage;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.coverage.CoverageQueries.Filter;
import com.regbridge.core.coverage.CoverageQueries.SummaryRow;
import com.regbridge.core.coverage.CoverageSummary.ProductCounts;
import com.regbridge.core.coverage.CoverageSummary.RegulationCounts;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coverage and gap report, read-only. The classification itself lives in the database function
 * coverage_cells(asOf) (V4, applicability in V5); this service picks the as-of date, filters, sorts and
 * shapes it. The report reflects current knowledge: applicability decisions count whatever asOf is;
 * asOf only selects which artifacts and regulations are in force.
 */
@Service
@Transactional(readOnly = true)
public class CoverageService {

	static final String APPLICABILITY_NOTE = "Applicability is recorded only where a reviewer confirmed "
			+ "'not applicable'; all other pairs are assumed to apply. Decisions reflect current knowledge: "
			+ "asOf only selects which artifacts and regulations are in force.";

	static final String UPCOMING_NOTE = "These regulations take effect after asOf and are not in the counts above; "
			+ "check them with a later asOf.";

	/** A cell is identified by (requirement, product): both ids are the stable tie-breaker. */
	static final SortOptions SORT = SortOptions.of("c.requirement_id, c.product_id",
			List.of(SortOptions.key("citation", "c.citation"),
					SortOptions.key("section", "c.section"),
					SortOptions.key("product", "c.product_code"),
					SortOptions.key("status", "c.status")),
			Sort.by("citation", "section", "product"));

	private final CoverageQueries queries;
	private final BusinessDate businessDate;

	public CoverageService(CoverageQueries queries, BusinessDate businessDate) {
		this.queries = queries;
		this.businessDate = businessDate;
	}

	/** Summary counts (2 statements). asOf defaults to today in India. */
	public CoverageSummary summary(LocalDate asOf, UUID regulationId, UUID productId) {
		LocalDate day = asOf != null ? asOf : businessDate.today();
		List<SummaryRow> rows = queries.summary(new Filter(day, regulationId, productId, null, null, null));
		SummaryRow total = only(rows, "total");
		SummaryRow requirements = only(rows, "requirements");
		List<ProductCounts> byProduct = rows.stream().filter(row -> row.dimension().equals("product"))
				.sorted(Comparator.comparing(SummaryRow::label))
				.map(row -> new ProductCounts(row.id(), row.label(), row.covered(), row.pending(), row.uncovered(),
						row.notApplicable()))
				.toList();
		List<RegulationCounts> byRegulation = rows.stream().filter(row -> row.dimension().equals("regulation"))
				.sorted(Comparator.comparing(SummaryRow::label))
				.map(row -> new RegulationCounts(row.id(), row.label(), row.covered(), row.pending(), row.uncovered(),
						row.notApplicable()))
				.toList();
		List<CoverageSummary.UpcomingRegulation> upcoming = queries.upcomingRegulations(day, regulationId);
		return new CoverageSummary(day, APPLICABILITY_NOTE,
				new CoverageSummary.Cells(total.covered() + total.pending() + total.uncovered() + total.notApplicable(),
						total.covered(), total.pending(), total.uncovered(), total.notApplicable()),
				new CoverageSummary.UncoveredByReason(total.noMappings(), total.allRejected(),
						total.approvedVersionNotInForce(), total.onlyExpiredVersions()),
				new CoverageSummary.Applicability(total.underReview(), total.notApplicableWithApprovedMappings()),
				// the 'requirements' row reuses the columns: covered = fully, pending = partly, uncovered = none
				new CoverageSummary.Requirements(requirements.covered() + requirements.pending() + requirements.uncovered()
						+ requirements.notApplicable(),
						requirements.covered(), requirements.pending(), requirements.uncovered(),
						requirements.notApplicable()),
				byProduct, byRegulation,
				new CoverageSummary.UpcomingRegulations(upcoming.size(), UPCOMING_NOTE, upcoming),
				total.syntheticCells());
	}

	/** One page of cells (1 or 2 statements). asOf defaults to today in India. */
	public PageResponse<CoverageCell> list(LocalDate asOf, UUID regulationId, UUID productId, CoverageStatus status,
			CoverageReason reason, Boolean hasApprovedMappings, Pageable pageable) {
		LocalDate day = asOf != null ? asOf : businessDate.today();
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		return PageResponse.of(queries.cells(new Filter(day, regulationId, productId, status, reason,
				hasApprovedMappings), sort, pageable),
				sort.applied());
	}

	private static SummaryRow only(List<SummaryRow> rows, String dimension) {
		return rows.stream().filter(row -> row.dimension().equals(dimension)).findFirst()
				.orElseThrow(() -> new IllegalStateException("Summary query returned no '" + dimension + "' row"));
	}
}
