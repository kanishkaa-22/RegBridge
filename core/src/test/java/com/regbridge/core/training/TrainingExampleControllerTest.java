package com.regbridge.core.training;

import static com.regbridge.core.testsupport.TestAuth.as;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.TestEntities;
import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.mapping.MappingOrigin;
import com.regbridge.core.mapping.MappingQueueItem.SuggestionRef;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.training.NotApplicableExample.ProductRef;
import com.regbridge.core.training.TrainingExample.ArtifactRef;
import com.regbridge.core.training.TrainingExample.RequirementRef;
import com.regbridge.core.user.NotAServiceAccountException;
import com.regbridge.core.user.UserRole;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer: parameter binding, the JSON shape (raw attributes, flags, run), errors. */
@WebMvcTest(controllers = TrainingExampleController.class)
@WithWebSecurity
@WithAuthenticatedUser(role = UserRole.service)
class TrainingExampleControllerTest {

	private static final UUID SERVICE = UUID.fromString("72bda4cd-8b65-54ca-a88c-f2beef0eb6dc");
	private static final UUID MAPPING = UUID.fromString("a1f00000-0000-4000-8000-000000000001");
	private static final UUID REQUIREMENT = UUID.fromString("b1f00000-0000-4000-8000-000000000002");
	private static final UUID FAMILY = UUID.fromString("b1f00000-0000-4000-8000-000000000001");
	private static final String ATTRIBUTES = "{\"resolve_days\": 15}";
	private static final RequirementRef REQ = new RequirementRef(REQUIREMENT, FAMILY, UUID.randomUUID(),
			"SYN-IRA/REG/2025/03", "Regulation 11(3)", "The insurer shall resolve every grievance within fourteen days.", List.of(), true);

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private TrainingExampleService service;

	@Test
	void filtersAreParsedAndAnExampleCarriesTextsRunFlagsAndRawAttributes() throws Exception {
		Instant after = Instant.parse("2026-09-01T00:00:00Z");
		when(service.mappings(eq(SERVICE), eq(MappingStatus.rejected), eq(after), any())).thenReturn(new PageResponse<>(
				List.of(new TrainingExample(MAPPING, MappingStatus.rejected, Instant.parse("2026-10-16T05:00:00Z"),
						MappingOrigin.ai_suggested, new BigDecimal("0.720"), "15 days does not comply with 14 days.",
						List.of("number_mismatch: 15 days vs 14 days"), null,
						new SuggestionRef(UUID.randomUUID(), "synthetic-mapper", "0.1"), REQ,
						new ArtifactRef(UUID.randomUUID(), UUID.randomUUID(), "SYN-CGL", "liability", ArtifactType.guideline,
								"CGL-G02", 1, "Grievance Redressal Procedure - Liability", "Resolve within 15 days of receipt.",
								ATTRIBUTES, LocalDate.of(2024, 4, 1), null),
						true)),
				0, 20, 1, 1, false, List.of("decidedAt,asc", "id,asc")));

		mvc.perform(get("/api/training-examples").with(as(SERVICE, UserRole.service)).with(csrf())
						.param("status", "rejected").param("decidedAfter", "2026-09-01T00:00:00Z"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].status").value("rejected"))
				.andExpect(jsonPath("$.items[0].decidedAt").value("2026-10-16T05:00:00Z"))
				.andExpect(jsonPath("$.items[0].comment").value("15 days does not comply with 14 days."))
				.andExpect(jsonPath("$.items[0].flags[0]").value("number_mismatch: 15 days vs 14 days"))
				.andExpect(jsonPath("$.items[0].suggestion.modelVersion").value("0.1"))
				.andExpect(jsonPath("$.items[0].requirement.familyId").value(FAMILY.toString()))
				.andExpect(jsonPath("$.items[0].artifact.lineOfBusiness").value("liability"))
				.andExpect(jsonPath("$.items[0].artifact.attributes.resolve_days").value(15))
				.andExpect(content().string(containsString("\"attributes\":" + ATTRIBUTES)))
				.andExpect(jsonPath("$.sort[0]").value("decidedAt,asc"));
	}

	@Test
	void notApplicableExamplesHaveTheProductAndTheWithdrawnMark() throws Exception {
		when(service.notApplicable(eq(SERVICE), isNull(), any())).thenReturn(new PageResponse<>(
				List.of(new NotApplicableExample(UUID.randomUUID(), Instant.parse("2026-09-22T05:30:00Z"),
						"Regulation 6(1) excludes motor insurance policies.", true, REQ,
						new ProductRef(UUID.randomUUID(), "SYN-CVP", "Commercial Vehicle Package", "motor_commercial"), true)),
				0, 20, 1, 1, false, List.of("decidedAt,asc", "id,asc")));

		mvc.perform(get("/api/training-examples/not-applicable").with(as(SERVICE, UserRole.service)).with(csrf()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].withdrawn").value(true))
				.andExpect(jsonPath("$.items[0].product.lineOfBusiness").value("motor_commercial"))
				.andExpect(jsonPath("$.items[0].requirement.section").value("Regulation 11(3)"));
	}

	@Test
	void badParametersAre400AndANonServiceAccountIs403() throws Exception {
		mvc.perform(get("/api/training-examples").with(as(SERVICE, UserRole.service)).with(csrf()).param("decidedAfter", "yesterday"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value(
						"Parameter 'decidedAfter' must be a timestamp (ISO-8601, e.g. 2026-10-17T06:30:00Z); got 'yesterday'."));
		mvc.perform(get("/api/training-examples").with(as(SERVICE, UserRole.service)).with(csrf()).param("status", "maybe"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("Parameter 'status' must be one of: pending, approved, rejected; got 'maybe'."));
		verifyNoInteractions(service);

		when(service.mappings(eq(SERVICE), isNull(), isNull(), any())).thenThrow(new NotAServiceAccountException(
				TestEntities.user("Synthetic Reviewer A", UserRole.reviewer, true, true), "Only a service account."));
		mvc.perform(get("/api/training-examples").with(as(SERVICE, UserRole.service)).with(csrf()))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:not-a-service-account"));
	}
}
