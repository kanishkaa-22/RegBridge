package com.regbridge.core.impact;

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
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer of the impact report: parameters, JSON shape (diff, links) and bad values. */
@WebMvcTest(controllers = ImpactController.class)
@WithWebSecurity
@WithAuthenticatedUser
class ImpactControllerTest {

	private static final UUID SOURCE = UUID.fromString("87590146-4a8e-5400-97fd-00aae0bfa38c");
	private static final UUID PRODUCT = UUID.fromString("a1b2c3d4-0000-5000-8000-000000000002");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private ImpactService service;

	@Test
	void listPassesFiltersAndShowsTheWordingDiffAndTheCarryForwardPath() throws Exception {
		ImpactItem item = new ImpactItem("mapping:" + SOURCE, ImpactType.requirement_superseded, ImpactState.open,
				ImpactProgress.none, ImpactUrgency.overdue, LocalDate.of(2026, 2, 3), -250,
				new ImpactItem.RegulationRef(UUID.randomUUID(), "SYN-IRA/REG/2025/03"),
				new ImpactItem.ProductRef(PRODUCT, "SYN-ECP"),
				new ImpactItem.Source("mapping", SOURCE, new ImpactItem.RequirementRef(UUID.randomUUID(),
						"Regulation 11(3)", false), new ImpactItem.SourceArtifact(UUID.randomUUID(), "form", "ECP-W01",
						1, LocalDate.of(2026, 4, 1)), "Synthetic Reviewer B", Instant.parse("2025-06-12T05:30:00Z")),
				new ImpactItem.Target(new ImpactItem.RequirementRef(UUID.randomUUID(), "Regulation 11(3)", true),
						new ImpactItem.TargetArtifact(UUID.randomUUID(), "ECP-W01", 2, LocalDate.of(2026, 4, 1))),
				new ImpactItem.NewVersionDecision(null, null, false),
				new ImpactItem.Wording("within fifteen days", "within fourteen days",
						WordDiff.diff("within fifteen days", "within fourteen days")),
				"/api/mappings/" + SOURCE + "/carry-forward", true);
		when(service.list(isNull(), eq(PRODUCT), eq(ImpactType.requirement_superseded), eq(ImpactState.open),
				eq(ImpactUrgency.overdue), any()))
				.thenReturn(new PageResponse<>(List.of(item), 0, 20, 1, 1, false, List.of("urgency,asc", "id,asc")));

		mvc.perform(get("/api/impacts").param("productId", PRODUCT.toString()).param("type", "requirement_superseded")
						.param("state", "open").param("urgency", "overdue"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].id").value("mapping:" + SOURCE))
				.andExpect(jsonPath("$.items[0].source.requirement.current").value(false))
				.andExpect(jsonPath("$.items[0].target.artifact.version").value(2))
				.andExpect(jsonPath("$.items[0].wording.diff[1].op").value("delete"))
				.andExpect(jsonPath("$.items[0].wording.diff[1].text").value("fifteen"))
				.andExpect(jsonPath("$.items[0].wording.diff[2].op").value("insert"))
				.andExpect(jsonPath("$.items[0].carryForward").value("/api/mappings/" + SOURCE + "/carry-forward"))
				.andExpect(jsonPath("$.items[0].daysUntilChange").value(-250))
				.andExpect(jsonPath("$.items[0].synthetic").value(true));
	}

	@Test
	void summaryShowsCountsByTypeProgressAndUrgency() throws Exception {
		when(service.summary(null, null)).thenReturn(new ImpactSummary(LocalDate.of(2026, 10, 11), 90, 7, 6, 1,
				new ImpactSummary.ByType(new ImpactSummary.StateCounts(3, 0), new ImpactSummary.StateCounts(3, 1)),
				new ImpactSummary.OpenByProgress(3, 3), new ImpactSummary.OpenByUrgency(5, 1, 0, 0),
				new ImpactSummary.Changes(1, 4), 7));

		mvc.perform(get("/api/impacts/summary"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.asOf").value("2026-10-11"))
				.andExpect(jsonPath("$.dueSoonDays").value(90))
				.andExpect(jsonPath("$.byType.artifact_new_version.resolved").value(1))
				.andExpect(jsonPath("$.openByUrgency.due_soon").value(1))
				.andExpect(jsonPath("$.changes.supersededRequirementsWithItems").value(1))
				.andExpect(jsonPath("$.changes.artifactFamiliesWithItems").value(4));
	}

	@Test
	void unknownEnumValuesAre400ListingTheAllowedValues() throws Exception {
		mvc.perform(get("/api/impacts").param("state", "closed"))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.detail").value("Parameter 'state' must be one of: open, resolved; got 'closed'."));
		mvc.perform(get("/api/impacts").param("urgency", "soon"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value(
						"Parameter 'urgency' must be one of: overdue, due_soon, upcoming, no_end_date; got 'soon'."));
		verifyNoInteractions(service);
	}
}
