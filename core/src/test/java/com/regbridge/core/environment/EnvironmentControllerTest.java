package com.regbridge.core.environment;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.regbridge.core.testsupport.TestAuth;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer: anyone may ask; only a logged-in person is told whether this is a single-operator environment. */
@WebMvcTest(EnvironmentController.class)
@WithWebSecurity
@WithAuthenticatedUser
class EnvironmentControllerTest {

	private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000e1");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private EnvironmentService service;

	@Test
	void anonymousCallersSeeTheKindAndTheOtherEnvironmentButNotTheReviewerSituation() throws Exception {
		when(service.environment(false))
				.thenReturn(new AppEnvironment(EnvironmentKind.real, "http://synthetic.localhost:8080", null, false));
		mvc.perform(get("/api/environment").with(anonymous()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.dataKind").value("real"))
				.andExpect(jsonPath("$.otherEnvironmentUrl").value("http://synthetic.localhost:8080"))
				.andExpect(jsonPath("$.singleOperator").isEmpty())
				.andExpect(jsonPath("$.synthetic").value(false));
		verify(service).environment(false);
	}

	@Test
	void aPersonIsToldWhetherASecondReviewerExists() throws Exception {
		when(service.environment(true)).thenReturn(new AppEnvironment(EnvironmentKind.real, null, true, false));
		mvc.perform(get("/api/environment").with(TestAuth.as(USER, UserRole.viewer)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.singleOperator").value(true))
				.andExpect(jsonPath("$.otherEnvironmentUrl").isEmpty());
		verify(service).environment(true);
	}

	@Test
	void aServiceAccountIsNotAPerson() throws Exception {
		when(service.environment(false))
				.thenReturn(new AppEnvironment(EnvironmentKind.synthetic, null, null, true));
		mvc.perform(get("/api/environment").with(TestAuth.as(USER, UserRole.service)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.dataKind").value("synthetic"))
				.andExpect(jsonPath("$.synthetic").value(true));
		verify(service).environment(false);
	}
}
