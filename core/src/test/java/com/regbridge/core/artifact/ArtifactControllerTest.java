package com.regbridge.core.artifact;

import static org.hamcrest.Matchers.containsString;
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

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer: filter parsing, raw JSON attributes, Problem Details errors. */
@WebMvcTest(ArtifactController.class)
@WithWebSecurity
@WithAuthenticatedUser
class ArtifactControllerTest {

	private static final UUID ID = UUID.fromString("3a3b3c3d-3e3f-4041-8243-444546474849");
	private static final UUID PRODUCT = UUID.fromString("4a4b4c4d-4e4f-4051-8253-545556575859");
	private static final String ATTRIBUTES = "{\"rows\": [{\"zone\": \"A\", \"rate_pct\": 1.664}]}";
	private static final PageResponse<ArtifactListItem> EMPTY =
			new PageResponse<>(List.of(), 0, 20, 0, 0, false, List.of("id,asc"));

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private ArtifactService service;

	@Test
	void filtersAreOptional() throws Exception {
		when(service.list(isNull(), isNull(), isNull(), eq(false), any())).thenReturn(EMPTY);

		mvc.perform(get("/api/artifacts")).andExpect(status().isOk());

		verify(service).list(isNull(), isNull(), isNull(), eq(false), any());
	}

	@Test
	void filtersAreParsedAndReachTheService() throws Exception {
		when(service.list(eq(PRODUCT), eq(ArtifactType.rate), eq(LocalDate.of(2026, 3, 31)), eq(false), any()))
				.thenReturn(new PageResponse<>(List.of(new ArtifactListItem(ID, PRODUCT, "SYN-CVP", ArtifactType.rate,
						"CVP-R01", 1, "Own Damage Rates", LocalDate.of(2024, 4, 1), LocalDate.of(2026, 4, 1), true)),
						0, 20, 1, 1, false, List.of("productCode,asc", "type,asc", "code,asc", "version,asc", "id,asc")));

		mvc.perform(get("/api/artifacts").param("productId", PRODUCT.toString()).param("type", "rate")
						.param("inForceOn", "2026-03-31"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].code").value("CVP-R01"))
				.andExpect(jsonPath("$.items[0].type").value("rate"))
				.andExpect(jsonPath("$.items[0].expirationDate").value("2026-04-01"))
				.andExpect(jsonPath("$.items[0].synthetic").value(true))
				.andExpect(jsonPath("$.items[0].body").doesNotExist())   // only with includeBody
				.andExpect(jsonPath("$.items[0].attributes").doesNotExist());
	}

	@Test
	void includeBodyAddsBodyAndRawAttributes() throws Exception {
		when(service.list(isNull(), isNull(), isNull(), eq(true), any()))
				.thenReturn(new PageResponse<>(List.of(new ArtifactListItem(ID, PRODUCT, "SYN-CGL", ArtifactType.rate,
						"CGL-R01", 2, "Base Rates", LocalDate.of(2026, 4, 1), null, true, "SYNTHETIC SAMPLE", ATTRIBUTES)),
						0, 20, 1, 1, false, List.of("id,asc")));

		mvc.perform(get("/api/artifacts").param("includeBody", "true"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].body").value("SYNTHETIC SAMPLE"))
				.andExpect(jsonPath("$.items[0].attributes.rows[0].zone").value("A"))
				.andExpect(content().string(containsString("\"attributes\":" + ATTRIBUTES)));
	}

	@Test
	void badDateIs400WithTheExpectedFormat() throws Exception {
		mvc.perform(get("/api/artifacts").param("inForceOn", "2026-13-01"))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.detail").value(
						"Parameter 'inForceOn' must be a date (YYYY-MM-DD); got '2026-13-01'."));
		verifyNoInteractions(service);
	}

	@Test
	void unknownTypeIs400ListingTheTypes() throws Exception {
		mvc.perform(get("/api/artifacts").param("type", "policy"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value(
						"Parameter 'type' must be one of: form, rule, rate, guideline; got 'policy'."));
		verifyNoInteractions(service);
	}

	@Test
	void detailShowsAttributesAsAJsonObjectNotAString() throws Exception {
		when(service.detail(ID)).thenReturn(new ArtifactDetail(ID, PRODUCT, "SYN-CGL", "Commercial General Liability",
				ArtifactType.rate, "CGL-R01", 2, "Base Rates", "SYNTHETIC SAMPLE", ATTRIBUTES, null,
				LocalDate.of(2026, 4, 1), null, true,
				List.of(new ArtifactDetail.Version(UUID.randomUUID(), 1, "Base Rates", LocalDate.of(2024, 4, 1),
								LocalDate.of(2026, 4, 1), true),
						new ArtifactDetail.Version(ID, 2, "Base Rates", LocalDate.of(2026, 4, 1), null, true)),
				List.of()));

		mvc.perform(get("/api/artifacts/" + ID))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.attributes.rows[0].zone").value("A"))
				.andExpect(jsonPath("$.attributes.rows[0].rate_pct").value(1.664))
				// written exactly as stored, not as an escaped string
				.andExpect(content().string(containsString("\"attributes\":" + ATTRIBUTES)))
				.andExpect(jsonPath("$.body").value("SYNTHETIC SAMPLE"))
				.andExpect(jsonPath("$.versions[0].version").value(1))
				.andExpect(jsonPath("$.versions[1].id").value(ID.toString()))
				.andExpect(jsonPath("$.mappings").isArray());
	}

	@Test
	void unknownArtifactIs404ProblemDetails() throws Exception {
		when(service.detail(ID)).thenThrow(new ResourceNotFoundException("artifact", ID));

		mvc.perform(get("/api/artifacts/" + ID))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:artifact-not-found"));
	}
}
