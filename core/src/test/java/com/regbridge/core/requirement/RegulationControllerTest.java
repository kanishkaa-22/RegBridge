package com.regbridge.core.requirement;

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

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer: page JSON shape, parameters reaching the service, Problem Details errors. */
@WebMvcTest(RegulationController.class)
@WithWebSecurity
@WithAuthenticatedUser
class RegulationControllerTest {

	private static final UUID ID = UUID.fromString("0f0e0d0c-0b0a-4908-8706-050403020100");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private RegulationService service;

	@Test
	void listReturnsThePageShapeAndPassesFiltersAndPaging() throws Exception {
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		when(service.list(eq("SYN-IRA"), eq("master_circular"), pageable.capture())).thenReturn(new PageResponse<>(
				List.of(new RegulationListItem(ID, "SYN-IRA/PFD/CIR/2025/41", "Circular", "master_circular",
						LocalDate.of(2025, 6, 10), null, null, "SYN-IRA", 1, true)),
				1, 1, 2, 2, false, List.of("publishedDate,desc", "id,asc")));

		mvc.perform(get("/api/regulations").param("regulator", "SYN-IRA").param("docType", "master_circular")
						.param("page", "1").param("size", "1").param("sort", "publishedDate,desc"))
				.andExpect(status().isOk())
				.andExpect(content().contentType(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.items[0].citation").value("SYN-IRA/PFD/CIR/2025/41"))
				.andExpect(jsonPath("$.items[0].publishedDate").value("2025-06-10"))
				.andExpect(jsonPath("$.items[0].currentRequirementCount").value(1))
				.andExpect(jsonPath("$.items[0].synthetic").value(true))
				.andExpect(jsonPath("$.page").value(1))
				.andExpect(jsonPath("$.totalItems").value(2))
				.andExpect(jsonPath("$.sort[0]").value("publishedDate,desc"));

		assertThat(pageable.getValue().getPageNumber()).isEqualTo(1);
		assertThat(pageable.getValue().getPageSize()).isEqualTo(1);
		assertThat(pageable.getValue().getSort().getOrderFor("publishedDate").isDescending()).isTrue();
	}

	@Test
	void filtersAreOptionalAndSizeIsCappedAt100() throws Exception {
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		when(service.list(isNull(), isNull(), pageable.capture()))
				.thenReturn(new PageResponse<>(List.of(), 0, 100, 0, 0, false, List.of("citation,asc", "id,asc")));

		mvc.perform(get("/api/regulations").param("size", "1000")).andExpect(status().isOk());

		assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
	}

	@Test
	void unknownSortKeyIs400() throws Exception {
		when(service.list(any(), any(), any())).thenThrow(new InvalidInputException(
				"Sort 'body' is not allowed; use one of: citation, title, publishedDate, effectiveDate."));

		mvc.perform(get("/api/regulations").param("sort", "body"))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:invalid-input"))
				.andExpect(jsonPath("$.detail").value(
						"Sort 'body' is not allowed; use one of: citation, title, publishedDate, effectiveDate."));
	}

	@Test
	void detailReturnsRegulatorAndRequirementSummaries() throws Exception {
		when(service.detail(ID)).thenReturn(new RegulationDetail(ID, "SYN-IRA/REG/2025/03", "Regulations",
				"regulations", LocalDate.of(2025, 3, 15), null, null, "https://example.invalid",
				new RegulationDetail.RegulatorSummary("SYN-IRA", "Synthetic Authority", "IN", true),
				List.of(new RegulationDetail.RequirementSummary(UUID.randomUUID(), "Regulation 11(3)", false,
						Instant.parse("2025-03-20T10:00:00Z"), true)),
				true));

		mvc.perform(get("/api/regulations/" + ID))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.regulator.code").value("SYN-IRA"))
				.andExpect(jsonPath("$.requirements[0].section").value("Regulation 11(3)"))
				.andExpect(jsonPath("$.requirements[0].current").value(false))
				.andExpect(jsonPath("$.requirements[0].retrievalDate").value("2025-03-20T10:00:00Z"))
				.andExpect(jsonPath("$.synthetic").value(true));
	}

	@Test
	void unknownRegulationIs404ProblemDetails() throws Exception {
		when(service.detail(ID)).thenThrow(new ResourceNotFoundException("regulation", ID));

		mvc.perform(get("/api/regulations/" + ID))
				.andExpect(status().isNotFound())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:regulation-not-found"))
				.andExpect(jsonPath("$.title").value("Regulation not found"))
				.andExpect(jsonPath("$.detail").value("No regulation with id " + ID + "."))
				.andExpect(jsonPath("$.instance").value("/api/regulations/" + ID))
				.andExpect(jsonPath("$.id").value(ID.toString()));
	}

	@Test
	void idThatIsNotAUuidIs400() throws Exception {
		mvc.perform(get("/api/regulations/abc"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("Path variable 'id' must be a UUID; got 'abc'."));
		verifyNoInteractions(service);
	}
}
