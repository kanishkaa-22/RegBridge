package com.regbridge.core.mapping;

import static com.regbridge.core.testsupport.TestAuth.as;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static com.regbridge.core.TestEntities.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.mapping.MappingQueueItem.ArtifactSummary;
import com.regbridge.core.mapping.MappingQueueItem.RequirementSummary;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.UserNotFoundException;
import com.regbridge.core.user.UserRole;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer with dev auth ON: status codes and the Problem Details JSON for every error. */
@WebMvcTest(controllers = MappingController.class)
@WithWebSecurity
@WithAuthenticatedUser
class MappingControllerTest {

	static final UUID REQUIREMENT_ID = UUID.fromString("e1e00000-0000-4000-8000-000000000001");
	static final UUID ARTIFACT_ID = UUID.fromString("e2e00000-0000-4000-8000-000000000002");


	private static final UUID MAPPING = UUID.fromString("2baef2c1-dcb3-58c4-84e4-30fd14b16496");
	private static final UUID USER = UUID.fromString("17708d35-ebe2-5b24-afac-8dc575a1db47");
	private static final String APPROVE = "/api/mappings/" + MAPPING + "/approve";
	private static final String REJECT = "/api/mappings/" + MAPPING + "/reject";
	private static final String PROBLEM = "urn:regbridge:problem:";
	private static final UUID AI_SERVICE = UUID.fromString("72bda4cd-8b65-54ca-a88c-f2beef0eb6dc");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private MappingQueueService queueService;

	@MockitoBean
	private MappingDecisionService decisionService;

	@MockitoBean
	private ManualMappingService manualMappingService;

	@MockitoBean
	private MappingHistoryService historyService;

	@MockitoBean
	private MappingCarryForwardService carryForwardService;

	@Test
	void approveReturnsTheUpdatedMappingInTheQueueShape() throws Exception {
		when(decisionService.approve(MAPPING, USER, "CIS covers all listed items.", null)).thenReturn(approvedItem());

		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"comment\":\"CIS covers all listed items.\"}"))
				.andExpect(status().isOk())
				.andExpect(content().contentType(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.id").value(MAPPING.toString()))
				.andExpect(jsonPath("$.status").value("approved"))
				.andExpect(jsonPath("$.reviewerName").value("Synthetic Reviewer A"))
				.andExpect(jsonPath("$.requirement.section").value("Regulation 8(2)"))
				.andExpect(jsonPath("$.requirement.id").value(REQUIREMENT_ID.toString()))
				.andExpect(jsonPath("$.artifact.id").value(ARTIFACT_ID.toString()))
				.andExpect(jsonPath("$.artifact.code").value("CVP-C01"));
	}

	@Test
	void theReviewTimeIsPassedOnWhenTheClientSendsIt() throws Exception {
		when(decisionService.approve(MAPPING, USER, null, 95)).thenReturn(approvedItem());
		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"reviewSeconds\":95}"))
				.andExpect(status().isOk());
		verify(decisionService).approve(MAPPING, USER, null, 95);

		when(decisionService.reject(MAPPING, USER, "Conflicts.", 40)).thenReturn(approvedItem());
		mvc.perform(post(REJECT).with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"Conflicts.\",\"reviewSeconds\":40}"))
				.andExpect(status().isOk());
		verify(decisionService).reject(MAPPING, USER, "Conflicts.", 40);
	}

	@Test
	void approveWithoutBodyPassesNullComment() throws Exception {
		when(decisionService.approve(MAPPING, USER, null, null)).thenReturn(approvedItem());

		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isOk());
	}

	@Test
	void rejectWithoutCommentIs400ProblemDetails() throws Exception {
		when(decisionService.reject(MAPPING, USER, null, null)).thenThrow(new CommentRequiredException());

		mvc.perform(post(REJECT).with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "comment-required"))
				.andExpect(jsonPath("$.title").value("Comment required"))
				.andExpect(jsonPath("$.status").value(400))
				.andExpect(jsonPath("$.detail").value(containsString("non-blank \"comment\"")))
				.andExpect(jsonPath("$.instance").value(REJECT));
	}

	@Test
	void viewerIs403() throws Exception {
		var viewer = user("Synthetic Viewer", UserRole.viewer, true, true);
		when(decisionService.approve(MAPPING, USER, null, null)).thenThrow(NotAllowedToReviewException.wrongRole(viewer));

		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value(PROBLEM + "not-allowed-to-review"))
				.andExpect(jsonPath("$.detail").value(
						"User 'Synthetic Viewer' has role 'viewer'; only reviewer or admin can review."))
				.andExpect(jsonPath("$.userId").value(viewer.getId().toString()));
	}

	@Test
	void unknownMappingIs404() throws Exception {
		when(decisionService.approve(MAPPING, USER, null, null)).thenThrow(new MappingNotFoundException(MAPPING));

		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.type").value(PROBLEM + "mapping-not-found"))
				.andExpect(jsonPath("$.mappingId").value(MAPPING.toString()));
	}

	@Test
	void unknownUserIs404() throws Exception {
		when(decisionService.approve(MAPPING, USER, null, null)).thenThrow(new UserNotFoundException(USER));

		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.type").value(PROBLEM + "user-not-found"))
				.andExpect(jsonPath("$.detail").value("No user with id " + USER + "."));
	}

	@Test
	void alreadyDecidedIs409WithDetails() throws Exception {
		Instant decidedAt = Instant.parse("2026-09-27T10:15:02.123456Z");
		when(decisionService.reject(MAPPING, USER, "late", null)).thenThrow(new MappingAlreadyDecidedException(
				MAPPING, MappingStatus.approved, "Synthetic Reviewer A", decidedAt));

		mvc.perform(post(REJECT).with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"late\"}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value(PROBLEM + "mapping-already-decided"))
				.andExpect(jsonPath("$.currentStatus").value("approved"))
				.andExpect(jsonPath("$.reviewedBy").value("Synthetic Reviewer A"))
				.andExpect(jsonPath("$.reviewedAt").value("2026-09-27T10:15:02.123456Z"));
	}

	@Test
	void idThatIsNotAUuidIs400() throws Exception {
		mvc.perform(post("/api/mappings/abc/approve").with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "invalid-input"))
				.andExpect(jsonPath("$.detail").value("Path variable 'id' must be a UUID; got 'abc'."));
		verifyNoInteractions(decisionService);
	}

	@Test
	void anonymousIs401EvenWithTheOldUserHeader() throws Exception {
		mvc.perform(post(APPROVE).with(anonymous()).with(csrf()).header("X-User-Id", USER.toString()))
				.andExpect(status().isUnauthorized())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "unauthenticated"))
				.andExpect(jsonPath("$.instance").value(APPROVE));
		verifyNoInteractions(decisionService);
	}

	@Test
	void aWriteWithoutTheCsrfTokenIs403() throws Exception {
		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value(PROBLEM + "csrf-invalid"));
		verifyNoInteractions(decisionService);
	}

	@Test
	void malformedJsonIs400() throws Exception {
		mvc.perform(post(REJECT).with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{not json"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.type").value(PROBLEM + "invalid-input"))
				.andExpect(jsonPath("$.detail").value("Request body is not valid JSON."));
		verifyNoInteractions(decisionService);
	}

	@Test
	void queueReturnsThePageObjectNotABareArray() throws Exception {
		when(queueService.listByStatus(eq(MappingStatus.approved), isNull(), any())).thenReturn(new PageResponse<>(
				List.of(approvedItem()), 0, 20, 1, 1, false, List.of("createdAt,asc", "confidence,desc", "id,asc")));

		mvc.perform(get("/api/mappings").param("status", "approved"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].id").value(MAPPING.toString()))
				.andExpect(jsonPath("$.items[0].synthetic").value(true))
				.andExpect(jsonPath("$.page").value(0))
				.andExpect(jsonPath("$.size").value(20))
				.andExpect(jsonPath("$.totalItems").value(1))
				.andExpect(jsonPath("$.totalPages").value(1))
				.andExpect(jsonPath("$.hasNext").value(false))
				.andExpect(jsonPath("$.sort[2]").value("id,asc"));
	}

	@Test
	void queuePagingParametersReachTheServiceAndSizeIsCappedAt100() throws Exception {
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		when(queueService.listByStatus(eq(MappingStatus.pending), isNull(), pageable.capture()))
				.thenReturn(new PageResponse<>(List.of(), 3, 100, 0, 0, false, List.of("id,asc")));

		mvc.perform(get("/api/mappings").param("page", "3").param("size", "500").param("sort", "confidence,desc"))
				.andExpect(status().isOk());

		assertPageable(pageable.getValue(), 3, 100, "confidence", false);
	}

	@Test
	void queueDefaultsToPage0Size20() throws Exception {
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		when(queueService.listByStatus(eq(MappingStatus.pending), isNull(), pageable.capture()))
				.thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, false, List.of("id,asc")));

		mvc.perform(get("/api/mappings")).andExpect(status().isOk());

		verify(queueService).listByStatus(eq(MappingStatus.pending), isNull(), any());
		assertThat(pageable.getValue().getPageNumber()).isZero();
		assertThat(pageable.getValue().getPageSize()).isEqualTo(20);
		assertThat(pageable.getValue().getSort().isUnsorted()).isTrue();
	}

	// ---------------- manual mappings (Feature 3) ----------------

	@Test
	void createReturns201WithLocationAndTheQueueItem() throws Exception {
		UUID requirement = UUID.randomUUID();
		UUID artifact = UUID.randomUUID();
		when(manualMappingService.create(USER, new CreateMappingRequest(requirement, artifact, "Covers it.")))
				.thenReturn(approvedItem());

		mvc.perform(post("/api/mappings").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"requirementId\":\"%s\",\"artifactId\":\"%s\",\"note\":\"Covers it.\"}"
								.formatted(requirement, artifact)))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "http://localhost/api/mappings/" + MAPPING))
				.andExpect(jsonPath("$.id").value(MAPPING.toString()))
				.andExpect(jsonPath("$.createdByName").value("Synthetic AI service"))
				.andExpect(jsonPath("$.createdById").value(AI_SERVICE.toString()))
				// an AI suggestion carries its rationale, flags and run in the mapping DTOs
				.andExpect(jsonPath("$.rationale").value("CVP-C01 lists every item the CIS must show."))
				.andExpect(jsonPath("$.flags[0]").value("number_mismatch: 15 days vs 14 days"))
				.andExpect(jsonPath("$.suggestion.model").value("synthetic-mapper"))
				.andExpect(jsonPath("$.suggestion.modelVersion").value("0.1"));
	}

	@Test
	void createWithAMalformedUuidInTheBodyIs400NamingTheField() throws Exception {
		mvc.perform(post("/api/mappings").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"requirementId\":\"not-a-uuid\",\"artifactId\":\"%s\"}".formatted(MAPPING)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.type").value(PROBLEM + "invalid-input"))
				.andExpect(jsonPath("$.detail").value("Field 'requirementId' must be a UUID."));
		verifyNoInteractions(manualMappingService);
	}

	@Test
	void createWithAMissingFieldIs400() throws Exception {
		when(manualMappingService.create(eq(USER), any()))
				.thenThrow(new InvalidInputException("Field 'artifactId' is required."));

		mvc.perform(post("/api/mappings").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"requirementId\":\"%s\"}".formatted(MAPPING)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("Field 'artifactId' is required."));
	}

	@Test
	void duplicateIs409NamingTheExistingMapping() throws Exception {
		when(manualMappingService.create(eq(USER), any())).thenThrow(new MappingAlreadyExistsException(
				"Regulation 14(2)", "CVP-G01", 1, MAPPING, MappingStatus.pending, MappingOrigin.ai_suggested));

		mvc.perform(post("/api/mappings").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isConflict())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "mapping-already-exists"))
				.andExpect(jsonPath("$.existingMappingId").value(MAPPING.toString()))
				.andExpect(jsonPath("$.existingStatus").value("pending"))
				.andExpect(jsonPath("$.existingOrigin").value("ai_suggested"));
	}

	@Test
	void brokenBusinessRulesAre422() throws Exception {
		UUID current = UUID.randomUUID();
		when(manualMappingService.create(eq(USER), any()))
				.thenThrow(new RequirementSupersededException(MAPPING, "Regulation 11(3)", current))
				.thenThrow(new ArtifactExpiredException(MAPPING, "CVP-W01", 1, LocalDate.of(2026, 4, 1),
						LocalDate.of(2026, 10, 10), current, 2))
				.thenThrow(new SyntheticRealMixException(true));

		for (String type : List.of("requirement-superseded", "artifact-expired", "synthetic-real-mix")) {
			mvc.perform(post("/api/mappings").with(as(USER, UserRole.reviewer)).with(csrf())
							.contentType(MediaType.APPLICATION_JSON).content("{}"))
					.andExpect(status().isUnprocessableContent())
					.andExpect(jsonPath("$.type").value(PROBLEM + type))
					.andExpect(jsonPath("$.status").value(422));
		}
	}

	@Test
	void makerCheckerIs403() throws Exception {
		when(decisionService.approve(MAPPING, USER, null, null))
				.thenThrow(new MakerCheckerException(MAPPING, "Synthetic Reviewer A"));

		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value(PROBLEM + "maker-checker"))
				.andExpect(jsonPath("$.detail").value("Synthetic Reviewer A created mapping " + MAPPING
						+ "; another reviewer must approve or reject it."))
				.andExpect(jsonPath("$.createdBy").value("Synthetic Reviewer A"));
	}

	@Test
	void historyShowsCurrentStateAndEventsWithChangesAsRealJson() throws Exception {
		UUID reviewerB = UUID.fromString("62437ca3-149a-5837-bfa8-6b09250b5cd8");
		when(historyService.history(MAPPING)).thenReturn(new MappingHistory(MAPPING,
				new MappingHistory.Current(MappingStatus.approved, MappingOrigin.manual, null,
						new MappingHistory.RequirementRef(UUID.randomUUID(), "SYN-IRA/REG/2025/03", "Regulation 17(1)"),
						new MappingHistory.ArtifactRef(UUID.randomUUID(), "SYN-CVP", "CVP-W01", 2),
						new MappingHistory.Person(USER, "Synthetic Reviewer A"),
						new MappingHistory.Person(reviewerB, "Synthetic Reviewer B"),
						Instant.parse("2026-10-10T05:11:56.420576Z"), "Covers it.", null, false, true, 3439, null, null,
						List.of(), null),
				List.of(new MappingHistory.Event(3439, "UPDATE", Instant.parse("2026-10-10T05:11:56.405952Z"),
						new MappingHistory.Person(reviewerB, "Synthetic Reviewer B"),
						"Approved by Synthetic Reviewer B without a comment.",
						"[{\"field\": \"reviewed_at\", \"old\": null, \"new\": \"2026-10-10T10:41:56.420576+05:30\"}, "
								+ "{\"field\": \"status\", \"old\": \"pending\", \"new\": \"approved\"}]"))));

		mvc.perform(get("/api/mappings/" + MAPPING + "/history"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.mappingId").value(MAPPING.toString()))
				.andExpect(jsonPath("$.current.status").value("approved"))
				.andExpect(jsonPath("$.current.reviewer.name").value("Synthetic Reviewer B"))
				.andExpect(jsonPath("$.current.artifact.code").value("CVP-W01"))
				.andExpect(jsonPath("$.current.deleted").value(false))
				.andExpect(jsonPath("$.events[0].summary").value("Approved by Synthetic Reviewer B without a comment."))
				.andExpect(jsonPath("$.events[0].at").value("2026-10-10T05:11:56.405952Z"))
				// changes are real JSON values, not an escaped string; timestamps inside as stored (+05:30)
				.andExpect(jsonPath("$.events[0].changes[0].field").value("reviewed_at"))
				.andExpect(jsonPath("$.events[0].changes[0].new").value("2026-10-10T10:41:56.420576+05:30"))
				.andExpect(jsonPath("$.events[0].changes[1].old").value("pending"));
	}

	@Test
	void historyOfAnUnknownMappingIs404() throws Exception {
		UUID unknown = UUID.randomUUID();
		when(historyService.history(unknown)).thenThrow(new MappingNotFoundException(unknown));

		mvc.perform(get("/api/mappings/" + unknown + "/history"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.type").value(PROBLEM + "mapping-not-found"));
	}

	@Test
	void getOneMappingByIdOr404() throws Exception {
		UUID unknown = UUID.randomUUID();
		when(queueService.get(MAPPING)).thenReturn(approvedItem());
		when(queueService.get(unknown)).thenThrow(new MappingNotFoundException(unknown));

		mvc.perform(get("/api/mappings/" + MAPPING))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(MAPPING.toString()));
		mvc.perform(get("/api/mappings/" + unknown))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.type").value(PROBLEM + "mapping-not-found"));
	}

	@Test
	void unknownStatusOnQueueIs400ListingAllowedValues() throws Exception {
		mvc.perform(get("/api/mappings").param("status", "maybe"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value(
						"Parameter 'status' must be one of: pending, approved, rejected; got 'maybe'."));
	}

	@Test
	void lockTimeoutIs409ResourceBusy() throws Exception {
		when(decisionService.approve(MAPPING, USER, null, null)).thenThrow(new CannotAcquireLockException("lock timeout"));

		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value(PROBLEM + "resource-busy"));
	}

	@Test
	void databaseRuleViolationIs500WithoutLeakingSql() throws Exception {
		when(decisionService.approve(MAPPING, USER, null, null))
				.thenThrow(new DataIntegrityViolationException("violates check constraint \"mapping_check\""));

		mvc.perform(post(APPROVE).with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isInternalServerError())
				.andExpect(jsonPath("$.type").value(PROBLEM + "internal-error"))
				.andExpect(content().string(not(containsString("mapping_check"))));
	}

	private static void assertPageable(Pageable pageable, int page, int size, String sortKey, boolean ascending) {
		assertThat(pageable.getPageNumber()).isEqualTo(page);
		assertThat(pageable.getPageSize()).isEqualTo(size);
		assertThat(pageable.getSort().getOrderFor(sortKey)).isNotNull()
				.extracting(order -> order.isAscending()).isEqualTo(ascending);
	}

	@Test
	void carryForwardReturns201WithTheNewMappingsLocationAndItsLink() throws Exception {
		UUID created = UUID.fromString("0e2a1d6b-7c11-4c0e-9d55-3c0d6c2f9a10");
		MappingQueueItem item = new MappingQueueItem(created, MappingStatus.pending, MappingOrigin.carried_forward, null,
				null, null, null,
				new RequirementSummary(REQUIREMENT_ID, "SYN-IRA/REG/2025/03", "Regulation 11(3)", "text", List.of(), true),
				new ArtifactSummary(ARTIFACT_ID, "SYN-ECP", ArtifactType.form, "ECP-W01", 2, "Wording"), true,
				"Synthetic Reviewer A", USER, "New wording covered too.", MAPPING, null, List.of(), null);
		when(carryForwardService.carryForward(MAPPING, USER, new CarryForwardRequest("New wording covered too.")))
				.thenReturn(item);

		mvc.perform(post("/api/mappings/" + MAPPING + "/carry-forward").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"New wording covered too.\"}"))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "http://localhost/api/mappings/" + created))
				.andExpect(jsonPath("$.origin").value("carried_forward"))
				.andExpect(jsonPath("$.status").value("pending"))
				.andExpect(jsonPath("$.carriedForwardFrom").value(MAPPING.toString()));
	}

	@Test
	void carryForwardErrorsAreProblemDetails() throws Exception {
		when(carryForwardService.carryForward(eq(MAPPING), eq(USER), any())).thenThrow(
				new NotCarriableException("Mapping", MAPPING, "pending", "an approved mapping"));

		mvc.perform(post("/api/mappings/" + MAPPING + "/carry-forward").with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value(PROBLEM + "not-carriable"))
				.andExpect(jsonPath("$.detail").value("Mapping " + MAPPING
						+ " is pending; only an approved mapping can be carried forward."))
				.andExpect(jsonPath("$.currentState").value("pending"));
	}

	private static MappingQueueItem approvedItem() {
		return new MappingQueueItem(MAPPING, MappingStatus.approved, MappingOrigin.ai_suggested,
				new BigDecimal("0.930"), "Synthetic Reviewer A", Instant.parse("2026-09-27T10:15:02.123456Z"),
				"CIS covers all listed items.",
				new RequirementSummary(REQUIREMENT_ID, "SYN-IRA/REG/2025/03", "Regulation 8(2)", "text", List.of(), true),
				new ArtifactSummary(ARTIFACT_ID, "SYN-CVP", ArtifactType.form, "CVP-C01", 1, "Customer Information Sheet"), true,
				"Synthetic AI service", AI_SERVICE, null, null, "CVP-C01 lists every item the CIS must show.",
				List.of("number_mismatch: 15 days vs 14 days"),
				new MappingQueueItem.SuggestionRef(UUID.fromString("1c963ffd-35d6-5461-98de-c637a4eaa5c2"),
						"synthetic-mapper", "0.1"));
	}

	@Test
	void flagFilterReachesTheService() throws Exception {
		when(queueService.listByStatus(eq(MappingStatus.pending), eq("audit"), any()))
				.thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, false, List.of("id,asc")));

		mvc.perform(get("/api/mappings").param("flag", "audit"))
				.andExpect(status().isOk());

		verify(queueService).listByStatus(eq(MappingStatus.pending), eq("audit"), any());
	}
}
