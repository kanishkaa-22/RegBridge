package com.regbridge.core.suggestion;

import static com.regbridge.core.testsupport.TestAuth.as;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.TestEntities;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.suggestion.SuggestionRunResult.ItemResult;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.NotAServiceAccountException;
import com.regbridge.core.user.UserRole;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer of the intake: binding (flags), 201 vs 200 (retry), the per-item JSON shape and errors. */
@WebMvcTest(controllers = SuggestionRunController.class)
@WithWebSecurity
@WithAuthenticatedUser
class SuggestionRunControllerTest {

	private static final UUID SERVICE = UUID.fromString("72bda4cd-8b65-54ca-a88c-f2beef0eb6dc");
	private static final UUID RUN = UUID.fromString("7c9e0f6a-2b3c-4d5e-8f90-a1b2c3d4e5f6");
	private static final UUID MAPPING = UUID.fromString("a1f00000-0000-4000-8000-000000000001");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private SuggestionIntakeService intake;

	@MockitoBean
	private SuggestionReadService reads;

	@Test
	void submitBindsTheRequestAndReturns201WithOneResultPerSuggestion() throws Exception {
		ArgumentCaptor<SubmitSuggestionsRequest> request = ArgumentCaptor.forClass(SubmitSuggestionsRequest.class);
		when(intake.submit(eq(SERVICE), request.capture())).thenReturn(new SuggestionRunResult(summary(), List.of(
				ItemResult.created(0, MAPPING, new BigDecimal("0.823")),
				ItemResult.skipped(1, SkipReason.pair_exists).withExisting(MAPPING, MappingStatus.pending)), false));

		mvc.perform(post("/api/suggestion-runs").with(as(SERVICE, UserRole.service)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"model": {"name": "synthetic-mapper", "version": "0.2"}, "idempotencyKey": "k1",
								 "suggestions": [
								  {"requirementId": "%s", "artifactId": "%s", "confidence": 0.8234, "rationale": "Matches.",
								   "flags": ["number_mismatch: 15 days vs 14 days"]},
								  {"requirementId": "%s", "artifactId": "%s", "confidence": 0.5, "rationale": "Again."}]}"""
								.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "http://localhost/api/suggestion-runs/" + RUN))
				.andExpect(jsonPath("$.replayed").value(false))
				.andExpect(jsonPath("$.run.counts.created").value(1))
				.andExpect(jsonPath("$.run.skippedByReason.pair_exists").value(1))
				.andExpect(jsonPath("$.items[0].result").value("created"))
				.andExpect(jsonPath("$.items[0].confidence").value(0.823))
				.andExpect(jsonPath("$.items[0].reason").doesNotExist())   // no null fields per item
				.andExpect(jsonPath("$.items[1].reason").value("pair_exists"))
				.andExpect(jsonPath("$.items[1].existingMappingId").value(MAPPING.toString()))
				.andExpect(jsonPath("$.items[1].mappingId").doesNotExist());
		SubmitSuggestionsRequest body = request.getValue();
		assertThat(body.idempotencyKey()).isEqualTo("k1");
		assertThat(body.suggestions().getFirst().confidence()).isEqualByComparingTo("0.8234");   // rounded by the service
		assertThat(body.suggestions().getFirst().flags()).containsExactly("number_mismatch: 15 days vs 14 days");
		assertThat(body.suggestions().get(1).flags()).isNull();
	}

	@Test
	void anIdempotentRetryIs200WithoutLocation() throws Exception {
		when(intake.submit(eq(SERVICE), any())).thenReturn(new SuggestionRunResult(summary(), null, true));

		mvc.perform(post("/api/suggestion-runs").with(as(SERVICE, UserRole.service)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
						.content("{}"))
				.andExpect(status().isOk())
				.andExpect(header().doesNotExist("Location"))
				.andExpect(jsonPath("$.replayed").value(true))
				.andExpect(jsonPath("$.run.id").value(RUN.toString()));
	}

	@Test
	void badInputIs400AndANonServiceAccountIs403() throws Exception {
		when(intake.submit(eq(SERVICE), any())).thenThrow(new InvalidInputException("A run has at most 200 suggestions; got 201."));
		mvc.perform(post("/api/suggestion-runs").with(as(SERVICE, UserRole.service)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
						.content("{}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("A run has at most 200 suggestions; got 201."));

		AppUser reviewer = TestEntities.user("Synthetic Reviewer A", UserRole.reviewer, true, true);
		when(intake.submit(eq(SERVICE), any())).thenThrow(new NotAServiceAccountException(reviewer, "Only a service account."));
		mvc.perform(post("/api/suggestion-runs").with(as(SERVICE, UserRole.service)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
						.content("{}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:not-a-service-account"));
	}

	private static SuggestionRunResult.SuggestionRunSummary summary() {
		return new SuggestionRunResult.SuggestionRunSummary(RUN, "synthetic-mapper", "0.2", "k1",
				new SuggestionRunResult.Person(SERVICE, "Synthetic AI service"), Instant.parse("2026-10-14T06:00:02Z"),
				new SuggestionRunResult.Counts(2, 1, 1), Map.of("pair_exists", 1L), new SuggestionRunResult.Decided(1, 0, 0), true);
	}
}
