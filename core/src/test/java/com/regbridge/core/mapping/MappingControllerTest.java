package com.regbridge.core.mapping;

import static com.regbridge.core.TestEntities.user;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.common.auth.DevAuthUserIdResolver;
import com.regbridge.core.mapping.MappingQueueItem.ArtifactSummary;
import com.regbridge.core.mapping.MappingQueueItem.RequirementSummary;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.UserNotFoundException;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer with dev auth ON: status codes and the Problem Details JSON for every error. */
@WebMvcTest(controllers = MappingController.class, properties = "regbridge.dev-auth.enabled=true")
@Import(DevAuthUserIdResolver.class)
class MappingControllerTest {

	private static final UUID MAPPING = UUID.fromString("2baef2c1-dcb3-58c4-84e4-30fd14b16496");
	private static final UUID USER = UUID.fromString("17708d35-ebe2-5b24-afac-8dc575a1db47");
	private static final String APPROVE = "/api/mappings/" + MAPPING + "/approve";
	private static final String REJECT = "/api/mappings/" + MAPPING + "/reject";
	private static final String PROBLEM = "urn:regbridge:problem:";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private MappingQueueService queueService;

	@MockitoBean
	private MappingDecisionService decisionService;

	@Test
	void approveReturnsTheUpdatedMappingInTheQueueShape() throws Exception {
		when(decisionService.approve(MAPPING, USER, "CIS covers all listed items.")).thenReturn(approvedItem());

		mvc.perform(post(APPROVE).header("X-User-Id", USER.toString())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"comment\":\"CIS covers all listed items.\"}"))
				.andExpect(status().isOk())
				.andExpect(content().contentType(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.id").value(MAPPING.toString()))
				.andExpect(jsonPath("$.status").value("approved"))
				.andExpect(jsonPath("$.reviewerName").value("Synthetic Reviewer A"))
				.andExpect(jsonPath("$.requirement.section").value("Regulation 8(2)"))
				.andExpect(jsonPath("$.artifact.code").value("CVP-C01"));
	}

	@Test
	void approveWithoutBodyPassesNullComment() throws Exception {
		when(decisionService.approve(MAPPING, USER, null)).thenReturn(approvedItem());

		mvc.perform(post(APPROVE).header("X-User-Id", USER.toString()))
				.andExpect(status().isOk());
	}

	@Test
	void rejectWithoutCommentIs400ProblemDetails() throws Exception {
		when(decisionService.reject(MAPPING, USER, null)).thenThrow(new CommentRequiredException());

		mvc.perform(post(REJECT).header("X-User-Id", USER.toString()))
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
		when(decisionService.approve(MAPPING, USER, null)).thenThrow(NotAllowedToReviewException.wrongRole(viewer));

		mvc.perform(post(APPROVE).header("X-User-Id", USER.toString()))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value(PROBLEM + "not-allowed-to-review"))
				.andExpect(jsonPath("$.detail").value(
						"User 'Synthetic Viewer' has role 'viewer'; only reviewer or admin can decide mappings."))
				.andExpect(jsonPath("$.userId").value(viewer.getId().toString()));
	}

	@Test
	void unknownMappingIs404() throws Exception {
		when(decisionService.approve(MAPPING, USER, null)).thenThrow(new MappingNotFoundException(MAPPING));

		mvc.perform(post(APPROVE).header("X-User-Id", USER.toString()))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.type").value(PROBLEM + "mapping-not-found"))
				.andExpect(jsonPath("$.mappingId").value(MAPPING.toString()));
	}

	@Test
	void unknownUserIs404() throws Exception {
		when(decisionService.approve(MAPPING, USER, null)).thenThrow(new UserNotFoundException(USER));

		mvc.perform(post(APPROVE).header("X-User-Id", USER.toString()))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.type").value(PROBLEM + "user-not-found"))
				.andExpect(jsonPath("$.detail").value("No user with id " + USER + " (from X-User-Id)."));
	}

	@Test
	void alreadyDecidedIs409WithDetails() throws Exception {
		Instant decidedAt = Instant.parse("2026-09-27T10:15:02.123456Z");
		when(decisionService.reject(MAPPING, USER, "late")).thenThrow(new MappingAlreadyDecidedException(
				MAPPING, MappingStatus.approved, "Synthetic Reviewer A", decidedAt));

		mvc.perform(post(REJECT).header("X-User-Id", USER.toString())
						.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"late\"}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value(PROBLEM + "mapping-already-decided"))
				.andExpect(jsonPath("$.currentStatus").value("approved"))
				.andExpect(jsonPath("$.reviewedBy").value("Synthetic Reviewer A"))
				.andExpect(jsonPath("$.reviewedAt").value("2026-09-27T10:15:02.123456Z"));
	}

	@Test
	void idThatIsNotAUuidIs400() throws Exception {
		mvc.perform(post("/api/mappings/abc/approve").header("X-User-Id", USER.toString()))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "invalid-input"))
				.andExpect(jsonPath("$.detail").value("Path variable 'id' must be a UUID; got 'abc'."));
		verifyNoInteractions(decisionService);
	}

	@Test
	void missingUserHeaderIs400() throws Exception {
		mvc.perform(post(APPROVE))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.type").value(PROBLEM + "invalid-input"))
				.andExpect(jsonPath("$.detail").value("Header 'X-User-Id' is required."));
		verifyNoInteractions(decisionService);
	}

	@Test
	void malformedJsonIs400() throws Exception {
		mvc.perform(post(REJECT).header("X-User-Id", USER.toString())
						.contentType(MediaType.APPLICATION_JSON).content("{not json"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.type").value(PROBLEM + "invalid-input"))
				.andExpect(jsonPath("$.detail").value("Request body is not valid JSON."));
		verifyNoInteractions(decisionService);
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
		when(decisionService.approve(MAPPING, USER, null)).thenThrow(new CannotAcquireLockException("lock timeout"));

		mvc.perform(post(APPROVE).header("X-User-Id", USER.toString()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value(PROBLEM + "resource-busy"));
	}

	@Test
	void databaseRuleViolationIs500WithoutLeakingSql() throws Exception {
		when(decisionService.approve(MAPPING, USER, null))
				.thenThrow(new DataIntegrityViolationException("violates check constraint \"mapping_check\""));

		mvc.perform(post(APPROVE).header("X-User-Id", USER.toString()))
				.andExpect(status().isInternalServerError())
				.andExpect(jsonPath("$.type").value(PROBLEM + "internal-error"))
				.andExpect(content().string(not(containsString("mapping_check"))));
	}

	private static MappingQueueItem approvedItem() {
		return new MappingQueueItem(MAPPING, MappingStatus.approved, MappingOrigin.ai_suggested,
				new BigDecimal("0.930"), "Synthetic Reviewer A", Instant.parse("2026-09-27T10:15:02.123456Z"),
				"CIS covers all listed items.",
				new RequirementSummary("SYN-IRA/REG/2025/03", "Regulation 8(2)", "text", true),
				new ArtifactSummary("SYN-CVP", ArtifactType.form, "CVP-C01", 1, "Customer Information Sheet"));
	}
}
