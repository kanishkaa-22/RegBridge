package com.regbridge.core.requirement;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.impact.WordDiff;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer: defaults, parameters reaching the service, JSON shape, Problem Details errors. */
@WebMvcTest(RequirementController.class)
@WithWebSecurity
@WithAuthenticatedUser
class RequirementControllerTest {

	private static final UUID ID = UUID.fromString("0a0b0c0d-0e0f-4011-8213-141516171819");
	private static final UUID OLDER = UUID.fromString("1a1b1c1d-1e1f-4021-8223-242526272829");
	private static final PageResponse<RequirementListItem> EMPTY =
			new PageResponse<>(List.of(), 0, 20, 0, 0, false, List.of("citation,asc", "section,asc", "id,asc"));

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private RequirementService service;

	@Test
	void currentDefaultsToTrueAndFiltersAreOptional() throws Exception {
		when(service.list(isNull(), eq(true), isNull(), any())).thenReturn(EMPTY);

		mvc.perform(get("/api/requirements")).andExpect(status().isOk());

		verify(service).list(isNull(), eq(true), isNull(), any());
	}

	@Test
	void filtersAndSearchReachTheService() throws Exception {
		when(service.list(eq(ID), eq(false), eq("claim survey"), any())).thenReturn(new PageResponse<>(
				List.of(new RequirementListItem(ID, OLDER, "SYN-IRA/REG/2025/03", "Regulation 14(5)", "text", List.of(), true,
						Instant.parse("2025-03-20T10:00:00Z"), 0.0125f, true)),
				0, 20, 1, 1, false, List.of("rank,desc", "id,asc")));

		mvc.perform(get("/api/requirements").param("regulationId", ID.toString()).param("current", "false")
						.param("q", "claim survey"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].section").value("Regulation 14(5)"))
				.andExpect(jsonPath("$.items[0].rank").value(0.0125))
				.andExpect(jsonPath("$.items[0].synthetic").value(true))
				.andExpect(jsonPath("$.sort[0]").value("rank,desc"));
	}

	@Test
	void regulationIdThatIsNotAUuidIs400() throws Exception {
		mvc.perform(get("/api/requirements").param("regulationId", "x"))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.detail").value("Parameter 'regulationId' must be a UUID; got 'x'."));
		verifyNoInteractions(service);
	}

	@Test
	void currentThatIsNotABooleanIs400() throws Exception {
		mvc.perform(get("/api/requirements").param("current", "maybe"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:invalid-input"));
		verifyNoInteractions(service);
	}

	@Test
	void tooLongSearchIs400() throws Exception {
		when(service.list(any(), eq(true), any(), any()))
				.thenThrow(new InvalidInputException("Parameter 'q' has 201 characters; the maximum is 200."));

		mvc.perform(get("/api/requirements").param("q", "a".repeat(201)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("Parameter 'q' has 201 characters; the maximum is 200."));
	}

	@Test
	void detailHasFullTextVersionHistoryAndMappings() throws Exception {
		when(service.detail(ID)).thenReturn(new RequirementDetail(ID, "Regulation 11(3)", "current wording", List.of(),
				"Source", "https://example.invalid", Instant.parse("2025-03-20T10:00:00Z"), true, OLDER, true,
				new RequirementDetail.RegulationRef(UUID.randomUUID(), "SYN-IRA/REG/2025/03", "Regulations",
						"regulations", "SYN-IRA", true),
				List.of(new RequirementDetail.Version(OLDER, "Regulation 11(3)", "old wording", false, null,
								Instant.parse("2025-03-01T10:00:00Z"), true, List.of()),
						new RequirementDetail.Version(ID, "Regulation 11(3)", "current wording", true, OLDER,
								Instant.parse("2025-03-20T10:00:00Z"), true, WordDiff.diff("old wording", "current wording"))),
				List.of()));

		mvc.perform(get("/api/requirements/" + ID))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.verbatimText").value("current wording"))
				.andExpect(jsonPath("$.supersedesId").value(OLDER.toString()))
				.andExpect(jsonPath("$.regulation.regulatorCode").value("SYN-IRA"))
				.andExpect(jsonPath("$.versions[0].verbatimText").value("old wording"))
				.andExpect(jsonPath("$.versions[0].supersedesId").doesNotExist())
				.andExpect(jsonPath("$.versions[1].supersedesId").value(OLDER.toString()))
				// the word diff from the previous version: none for the first, segments {op, text} for the next
				.andExpect(jsonPath("$.versions[0].changesFromPrevious").isEmpty())
				.andExpect(jsonPath("$.versions[1].changesFromPrevious[0].op").value("delete"))
				.andExpect(jsonPath("$.versions[1].changesFromPrevious[0].text").value("old"))
				.andExpect(jsonPath("$.mappings").isArray());
	}

	@Test
	void unknownRequirementIs404ProblemDetails() throws Exception {
		when(service.detail(ID)).thenThrow(new ResourceNotFoundException("requirement", ID));

		mvc.perform(get("/api/requirements/" + ID))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:requirement-not-found"))
				.andExpect(jsonPath("$.title").value("Requirement not found"));
	}
}
