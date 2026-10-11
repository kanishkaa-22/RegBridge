package com.regbridge.core.mapping;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.regbridge.core.common.auth.DevAuthUserIdResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * HTTP layer with the SHIPPED configuration: regbridge.dev-auth.enabled is not set, so it must
 * default to false. A valid X-User-Id header is then ignored, and no decision reaches the service.
 */
@WebMvcTest(controllers = MappingController.class)
@Import(DevAuthUserIdResolver.class)
class MappingControllerDevAuthDisabledTest {

	private static final String MAPPING = "2baef2c1-dcb3-58c4-84e4-30fd14b16496";
	private static final String REVIEWER_A = "17708d35-ebe2-5b24-afac-8dc575a1db47";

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
	void approveIsRefusedEvenWithAValidReviewerHeader() throws Exception {
		mvc.perform(post("/api/mappings/" + MAPPING + "/approve").header("X-User-Id", REVIEWER_A))
				.andExpect(status().isForbidden())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:user-identity-unavailable"))
				.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(
						"regbridge.dev-auth.enabled=false")));
		verifyNoInteractions(decisionService);
	}

	@Test
	void rejectIsRefusedEvenWithAValidReviewerHeader() throws Exception {
		mvc.perform(post("/api/mappings/" + MAPPING + "/reject").header("X-User-Id", REVIEWER_A)
						.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"no\"}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:user-identity-unavailable"));
		verifyNoInteractions(decisionService);
	}

	@Test
	void creatingAMappingIsRefusedEvenWithAValidReviewerHeader() throws Exception {
		mvc.perform(post("/api/mappings").header("X-User-Id", REVIEWER_A)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"requirementId\":\"" + MAPPING + "\",\"artifactId\":\"" + MAPPING + "\"}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:user-identity-unavailable"));
		verifyNoInteractions(manualMappingService);
	}

	@Test
	void readOnlyQueueStillWorks() throws Exception {
		mvc.perform(get("/api/mappings")).andExpect(status().isOk());
	}
}
