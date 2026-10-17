package com.regbridge.core.applicability;

import static com.regbridge.core.testsupport.TestAuth.as;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.applicability.ApplicabilityItem.Person;
import com.regbridge.core.applicability.ApplicabilityItem.ProductRef;
import com.regbridge.core.applicability.ApplicabilityItem.RequirementRef;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.mapping.CommentRequiredException;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer with dev auth ON: routes, 201 + Location, bodies, filters and the Problem Details of each error. */
@WebMvcTest(controllers = ApplicabilityController.class)
@WithWebSecurity
@WithAuthenticatedUser
class ApplicabilityControllerTest {

	private static final UUID DECISION = UUID.fromString("4515fe95-b980-597d-92d4-667d65deb5e4");
	private static final UUID REQUIREMENT = UUID.fromString("a1b2c3d4-0000-5000-8000-000000000001");
	private static final UUID PRODUCT = UUID.fromString("a1b2c3d4-0000-5000-8000-000000000002");
	private static final UUID USER = UUID.fromString("17708d35-ebe2-5b24-afac-8dc575a1db47");
	private static final String PROBLEM = "urn:regbridge:problem:";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private ApplicabilityService service;

	@MockitoBean
	private ApplicabilityReadService readService;

	@Test
	void proposeReturns201WithLocationAndThePendingDecision() throws Exception {
		when(service.propose(USER, new ProposeApplicabilityRequest(REQUIREMENT, PRODUCT, "Fleet product.")))
				.thenReturn(item(ApplicabilityStatus.pending));

		mvc.perform(post("/api/applicability").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"requirementId\":\"%s\",\"productId\":\"%s\",\"reason\":\"Fleet product.\"}"
								.formatted(REQUIREMENT, PRODUCT)))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "http://localhost/api/applicability/" + DECISION))
				.andExpect(jsonPath("$.id").value(DECISION.toString()))
				.andExpect(jsonPath("$.kind").value("not_applicable"))
				.andExpect(jsonPath("$.status").value("pending"))
				.andExpect(jsonPath("$.active").value(true))
				.andExpect(jsonPath("$.requirement.section").value("Regulation 6(1)"))
				.andExpect(jsonPath("$.product.code").value("SYN-CVP"))
				.andExpect(jsonPath("$.createdBy.name").value("Synthetic Reviewer A"))
				.andExpect(jsonPath("$.reviewer").doesNotExist())
				.andExpect(jsonPath("$.synthetic").value(true));
	}

	@Test
	void withdrawReturns201WithTheNewWithdrawalsLocation() throws Exception {
		UUID withdrawalId = UUID.randomUUID();
		ApplicabilityItem withdrawal = new ApplicabilityItem(withdrawalId, ApplicabilityKind.withdrawal,
				ApplicabilityStatus.pending, false, requirement(), product(), "Back in scope.", person(),
				Instant.parse("2026-10-10T05:00:00Z"), null, null, null, DECISION, null, true, null);
		when(service.withdraw(eq(DECISION), eq(USER), eq(new WithdrawApplicabilityRequest("Back in scope."))))
				.thenReturn(withdrawal);

		mvc.perform(post("/api/applicability/" + DECISION + "/withdraw").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Back in scope.\"}"))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "http://localhost/api/applicability/" + withdrawalId))
				.andExpect(jsonPath("$.kind").value("withdrawal"))
				.andExpect(jsonPath("$.supersedesId").value(DECISION.toString()));
	}

	@Test
	void carryForwardReturns201WithTheNewDecisionAndItsLink() throws Exception {
		UUID carried = UUID.randomUUID();
		ApplicabilityItem item = new ApplicabilityItem(carried, ApplicabilityKind.not_applicable,
				ApplicabilityStatus.pending, true, requirement(), product(), "New reason.", person(),
				Instant.parse("2026-10-11T05:00:00Z"), null, null, null, null, null, true, DECISION);
		when(service.carryForward(DECISION, USER, new CarryForwardApplicabilityRequest("New reason."))).thenReturn(item);

		mvc.perform(post("/api/applicability/" + DECISION + "/carry-forward").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"New reason.\"}"))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "http://localhost/api/applicability/" + carried))
				.andExpect(jsonPath("$.status").value("pending"))
				.andExpect(jsonPath("$.carriedForwardFrom").value(DECISION.toString()));
	}

	@Test
	void confirmAndRejectPassTheComment() throws Exception {
		when(service.confirm(DECISION, USER, null)).thenReturn(item(ApplicabilityStatus.confirmed));
		when(service.reject(DECISION, USER, "It applies.")).thenReturn(item(ApplicabilityStatus.rejected));

		mvc.perform(post("/api/applicability/" + DECISION + "/confirm").with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("confirmed"));
		mvc.perform(post("/api/applicability/" + DECISION + "/reject").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"It applies.\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("rejected"));
	}

	@Test
	void listPassesFiltersAndPaging() throws Exception {
		ArgumentCaptor<ApplicabilityQueries.Filter> filter = ArgumentCaptor.forClass(ApplicabilityQueries.Filter.class);
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		when(readService.list(filter.capture(), pageable.capture())).thenReturn(new PageResponse<>(
				List.of(item(ApplicabilityStatus.confirmed)), 0, 100, 1, 1, false, List.of("createdAt,desc", "id,asc")));

		mvc.perform(get("/api/applicability").param("productId", PRODUCT.toString()).param("status", "confirmed")
						.param("kind", "not_applicable").param("active", "true").param("size", "500"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].id").value(DECISION.toString()))
				.andExpect(jsonPath("$.sort[0]").value("createdAt,desc"));

		assertThat(filter.getValue()).isEqualTo(new ApplicabilityQueries.Filter(null, PRODUCT,
				ApplicabilityStatus.confirmed, ApplicabilityKind.not_applicable, true));
		assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
	}

	@Test
	void historyReturnsChangesAsRealJson() throws Exception {
		when(readService.history(DECISION)).thenReturn(new ApplicabilityHistory(DECISION, List.of(
				new ApplicabilityHistory.Event(3440, "UPDATE", Instant.parse("2026-10-10T05:00:00Z"), person(),
						"Confirmed by Synthetic Reviewer A without a comment.",
						"[{\"field\": \"status\", \"old\": \"pending\", \"new\": \"confirmed\"}]"))));

		mvc.perform(get("/api/applicability/" + DECISION + "/history"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.events[0].summary").value("Confirmed by Synthetic Reviewer A without a comment."))
				.andExpect(jsonPath("$.events[0].changes[0].new").value("confirmed"));
	}

	@Test
	void errorsAreProblemDetails() throws Exception {
		when(readService.get(DECISION)).thenThrow(new ApplicabilityNotFoundException(DECISION));
		when(service.confirm(DECISION, USER, null)).thenThrow(
				new ApplicabilityMakerCheckerException(DECISION, ApplicabilityKind.not_applicable, "Synthetic Reviewer A"));
		when(service.reject(DECISION, USER, null)).thenThrow(new CommentRequiredException());
		when(service.propose(any(), any())).thenThrow(new ApplicabilityDecisionExistsException("Regulation 6(1)",
				"SYN-CVP", DECISION, ApplicabilityStatus.confirmed));

		mvc.perform(get("/api/applicability/" + DECISION))
				.andExpect(status().isNotFound())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "applicability-decision-not-found"));
		mvc.perform(post("/api/applicability/" + DECISION + "/confirm").with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value(PROBLEM + "maker-checker"))
				.andExpect(jsonPath("$.detail").value("Synthetic Reviewer A proposed applicability decision " + DECISION
						+ "; another reviewer must confirm or reject it."));
		mvc.perform(post("/api/applicability/" + DECISION + "/reject").with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.type").value(PROBLEM + "comment-required"));
		mvc.perform(post("/api/applicability").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value(PROBLEM + "applicability-decision-exists"))
				.andExpect(jsonPath("$.existingDecisionId").value(DECISION.toString()))
				.andExpect(jsonPath("$.existingStatus").value("confirmed"));
	}

	@Test
	void badFilterValuesAre400ListingTheAllowedValues() throws Exception {
		mvc.perform(get("/api/applicability").param("kind", "maybe"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value(
						"Parameter 'kind' must be one of: not_applicable, withdrawal; got 'maybe'."));
		mvc.perform(post("/api/applicability").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"requirementId\":\"abc\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("Field 'requirementId' must be a UUID."));
		verifyNoInteractions(service, readService);
	}

	@Test
	void writesNeedALoggedInUserAndTheOldUserHeaderMeansNothing() throws Exception {
		mvc.perform(post("/api/applicability/" + DECISION + "/confirm").with(anonymous()).with(csrf())
						.header("X-User-Id", USER.toString()))
				.andExpect(status().isUnauthorized())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:unauthenticated"));
		verifyNoInteractions(service);
	}

	private static ApplicabilityItem item(ApplicabilityStatus status) {
		return new ApplicabilityItem(DECISION, ApplicabilityKind.not_applicable, status,
				status != ApplicabilityStatus.rejected, requirement(), product(), "Fleet product.", person(),
				Instant.parse("2026-10-10T05:00:00Z"), null, null, null, null, null, true, null);
	}

	private static RequirementRef requirement() {
		return new RequirementRef(REQUIREMENT, "SYN-IRA/REG/2025/03", "Regulation 6(1)", true);
	}

	private static ProductRef product() {
		return new ProductRef(PRODUCT, "SYN-CVP");
	}

	private static Person person() {
		return new Person(USER, "Synthetic Reviewer A");
	}
}
