package com.regbridge.core.coverage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.coverage.CoverageQueries.Filter;
import com.regbridge.core.coverage.CoverageQueries.SummaryRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** Service-layer unit test: no Spring context, no database. */
@ExtendWith(MockitoExtension.class)
class CoverageServiceTest {

	/** 20:00 UTC on 31 March is already 1 April in India. */
	private static final Instant NOW = Instant.parse("2026-03-31T20:00:00Z");
	private static final LocalDate TODAY_IST = LocalDate.of(2026, 4, 1);

	@Mock
	private CoverageQueries queries;

	private CoverageService service;

	private final UUID cgl = UUID.randomUUID();
	private final UUID cvp = UUID.randomUUID();
	private final UUID regulation = UUID.randomUUID();

	@BeforeEach
	void setUp() {
		service = new CoverageService(queries, new BusinessDate(Clock.fixed(NOW, ZoneOffset.UTC)));
	}

	@Test
	void asOfDefaultsToTodayInIndia() {
		ArgumentCaptor<Filter> filter = ArgumentCaptor.forClass(Filter.class);
		when(queries.cells(filter.capture(), any(), any())).thenReturn(new PageImpl<>(List.of()));

		service.list(null, null, null, null, null, null, PageRequest.of(0, 20));

		assertThat(filter.getValue().asOf()).isEqualTo(TODAY_IST);
	}

	@Test
	void explicitAsOfAndFiltersAreUsedAsGiven() {
		ArgumentCaptor<Filter> filter = ArgumentCaptor.forClass(Filter.class);
		when(queries.cells(filter.capture(), any(), any())).thenReturn(new PageImpl<>(List.of()));
		LocalDate launch = LocalDate.of(2026, 4, 1);

		service.list(launch, regulation, cvp, CoverageStatus.uncovered, CoverageReason.all_rejected, true,
				PageRequest.of(0, 20));

		assertThat(filter.getValue()).isEqualTo(
				new Filter(launch, regulation, cvp, CoverageStatus.uncovered, CoverageReason.all_rejected, true));
	}

	@Test
	void defaultSortIsCitationSectionProductThenTheCellIds() {
		ArgumentCaptor<SortOptions.Resolved> sort = ArgumentCaptor.forClass(SortOptions.Resolved.class);
		when(queries.cells(any(), sort.capture(), any())).thenReturn(new PageImpl<>(List.of()));

		PageResponse<CoverageCell> page = service.list(null, null, null, null, null, null, PageRequest.of(0, 20));

		assertThat(sort.getValue().orderBy()).isEqualTo(
				"order by c.citation asc, c.section asc, c.product_code asc, c.requirement_id, c.product_id asc");
		assertThat(page.sort()).containsExactly("citation,asc", "section,asc", "product,asc", "id,asc");
	}

	@Test
	void unknownSortKeyIs400AndNothingRuns() {
		assertThatThrownBy(() -> service.list(null, null, null, null, null, null,
				PageRequest.of(0, 20, Sort.by("reason"))))
				.isInstanceOf(InvalidInputException.class)
				.hasMessage("Sort 'reason' is not allowed; use one of: citation, section, product, status.");
		verifyNoInteractions(queries);
	}

	@Test
	void summaryAssemblesCountsRollUpNotesAndUpcomingRegulations() {
		// columns: covered, pending, uncovered, notApplicable, 4 reasons, underReview, naWithApproved, synthetic
		when(queries.summary(new Filter(TODAY_IST, null, null, null, null, null))).thenReturn(List.of(
				new SummaryRow("total", null, null, 5, 11, 11, 3, 8, 3, 0, 0, 1, 1, 30),
				new SummaryRow("product", cvp, "SYN-CVP", 4, 4, 1, 1, 0, 0, 0, 0, 0, 1, 10),
				new SummaryRow("product", cgl, "SYN-CGL", 1, 4, 4, 1, 0, 0, 0, 0, 1, 0, 10),
				new SummaryRow("regulation", regulation, "SYN-IRA/REG/2025/03", 4, 10, 8, 2, 0, 0, 0, 0, 0, 0, 24),
				new SummaryRow("requirements", null, null, 0, 4, 5, 1, 0, 0, 0, 0, 0, 0, 0)));
		CoverageSummary.UpcomingRegulation upcoming =
				new CoverageSummary.UpcomingRegulation(UUID.randomUUID(), "SYN-IRA/NEW/2027/01", LocalDate.of(2027, 1, 1));
		when(queries.upcomingRegulations(eq(TODAY_IST), eq(null))).thenReturn(List.of(upcoming));

		CoverageSummary summary = service.summary(null, null, null);

		assertThat(summary.asOf()).isEqualTo(TODAY_IST);
		assertThat(summary.note()).isEqualTo("Applicability is recorded only where a reviewer confirmed "
				+ "'not applicable'; all other pairs are assumed to apply. Decisions reflect current knowledge: "
				+ "asOf only selects which artifacts and regulations are in force.");
		assertThat(summary.cells()).isEqualTo(new CoverageSummary.Cells(30, 5, 11, 11, 3));
		assertThat(summary.uncoveredByReason()).isEqualTo(new CoverageSummary.UncoveredByReason(8, 3, 0, 0));
		assertThat(summary.applicability()).isEqualTo(new CoverageSummary.Applicability(1, 1));
		assertThat(summary.requirements()).isEqualTo(new CoverageSummary.Requirements(10, 0, 4, 5, 1));
		assertThat(summary.byProduct()).extracting(CoverageSummary.ProductCounts::notApplicable).containsExactly(1L, 1L);
		assertThat(summary.byProduct()).extracting(CoverageSummary.ProductCounts::productCode)
				.containsExactly("SYN-CGL", "SYN-CVP");   // sorted by code
		assertThat(summary.byRegulation()).singleElement()
				.satisfies(r -> assertThat(r.uncovered()).isEqualTo(8));
		assertThat(summary.upcomingRegulations().count()).isEqualTo(1);
		assertThat(summary.upcomingRegulations().items()).containsExactly(upcoming);
		assertThat(summary.upcomingRegulations().note()).contains("check them with a later asOf");
		assertThat(summary.syntheticCells()).isEqualTo(30);
	}
}
