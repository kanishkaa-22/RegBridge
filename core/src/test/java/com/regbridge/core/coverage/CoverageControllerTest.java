package com.regbridge.core.coverage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer: parameter parsing, JSON shapes, Problem Details errors. */
@WebMvcTest(CoverageController.class)
class CoverageControllerTest {

	private static final UUID REQUIREMENT = UUID.fromString("87f86f8d-d329-5507-b51e-403e6c048810");
	private static final UUID CGL = UUID.fromString("a059914f-940e-5874-96a9-b4af82aab618");
	private static final UUID REGULATION = UUID.fromString("43c93915-b842-5a47-9e3d-bba5be953471");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private CoverageService service;

	@Test
	void listShowsTheGapWithItsLastRejectionAndAssumedApplicability() throws Exception {
		CoverageCell gap = new CoverageCell(REQUIREMENT, REGULATION, "SYN-IRA/REG/2025/03", "Regulation 11(3)", CGL,
				"SYN-CGL", CoverageStatus.uncovered, CoverageReason.all_rejected, 0, 0, 0, 1, List.of(),
				new CoverageCell.LastRejection("CGL-G02 v1", "Guideline CGL-G02 still says 15 days.",
						Instant.parse("2026-09-28T13:37:44.523153Z")),
				"assumed", true);
		when(service.list(isNull(), isNull(), eq(CGL), eq(CoverageStatus.uncovered), isNull(), any()))
				.thenReturn(new PageResponse<>(List.of(gap), 0, 20, 1, 1, false,
						List.of("citation,asc", "section,asc", "product,asc", "id,asc")));

		mvc.perform(get("/api/coverage").param("productId", CGL.toString()).param("status", "uncovered"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].status").value("uncovered"))
				.andExpect(jsonPath("$.items[0].reason").value("all_rejected"))
				.andExpect(jsonPath("$.items[0].coveringArtifacts").isEmpty())
				.andExpect(jsonPath("$.items[0].lastRejection.artifact").value("CGL-G02 v1"))
				.andExpect(jsonPath("$.items[0].lastRejection.comment").value("Guideline CGL-G02 still says 15 days."))
				.andExpect(jsonPath("$.items[0].applicability").value("assumed"))
				.andExpect(jsonPath("$.items[0].synthetic").value(true))
				.andExpect(jsonPath("$.totalItems").value(1));
	}

	@Test
	void asOfIsParsedAndSizeIsCappedAt100() throws Exception {
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		when(service.list(eq(LocalDate.of(2026, 3, 31)), isNull(), isNull(), isNull(), isNull(), pageable.capture()))
				.thenReturn(new PageResponse<>(List.of(), 0, 100, 0, 0, false, List.of("id,asc")));

		mvc.perform(get("/api/coverage").param("asOf", "2026-03-31").param("size", "999"))
				.andExpect(status().isOk());

		assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
	}

	@Test
	void summaryShowsCountsApplicabilityAndUpcomingRegulations() throws Exception {
		when(service.summary(isNull(), isNull(), isNull())).thenReturn(new CoverageSummary(LocalDate.of(2026, 10, 10),
				"assumed", "Applicability isn't recorded yet.", new CoverageSummary.Cells(30, 5, 11, 14),
				new CoverageSummary.UncoveredByReason(11, 3, 0, 0), new CoverageSummary.Requirements(10, 0, 4, 6),
				List.of(new CoverageSummary.ProductCounts(CGL, "SYN-CGL", 1, 4, 5)),
				List.of(new CoverageSummary.RegulationCounts(REGULATION, "SYN-IRA/REG/2025/03", 4, 10, 10)),
				new CoverageSummary.UpcomingRegulations(0, "These regulations take effect after asOf.", List.of()),
				30));

		mvc.perform(get("/api/coverage/summary"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.asOf").value("2026-10-10"))
				.andExpect(jsonPath("$.applicability").value("assumed"))
				.andExpect(jsonPath("$.cells.covered").value(5))
				.andExpect(jsonPath("$.uncoveredByReason.all_rejected").value(3))
				.andExpect(jsonPath("$.requirements.partlyCovered").value(4))
				.andExpect(jsonPath("$.byProduct[0].productCode").value("SYN-CGL"))
				.andExpect(jsonPath("$.byRegulation[0].citation").value("SYN-IRA/REG/2025/03"))
				.andExpect(jsonPath("$.upcomingRegulations.count").value(0))
				.andExpect(jsonPath("$.syntheticCells").value(30));
	}

	@Test
	void badAsOfIs400() throws Exception {
		mvc.perform(get("/api/coverage/summary").param("asOf", "10-10-2026"))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.detail").value("Parameter 'asOf' must be a date (YYYY-MM-DD); got '10-10-2026'."));
		verifyNoInteractions(service);
	}

	@Test
	void unknownStatusOrReasonIs400ListingTheValues() throws Exception {
		mvc.perform(get("/api/coverage").param("status", "partly"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value(
						"Parameter 'status' must be one of: covered, pending, uncovered; got 'partly'."));
		mvc.perform(get("/api/coverage").param("reason", "not_applicable"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("Parameter 'reason' must be one of: no_mappings, all_rejected, "
						+ "approved_version_not_in_force, only_expired_versions; got 'not_applicable'."));
		verifyNoInteractions(service);
	}
}
