package com.regbridge.core.security;

import static com.regbridge.core.testsupport.TestAuth.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.time.ClockConfig;
import com.regbridge.core.testsupport.TestAuth;
import com.regbridge.core.testsupport.WithWebSecurity;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * The security layer over HTTP (MockMvc, services mocked): CSRF, login errors and the per-address limit, the
 * session-only and API-key-only rules, the temporary-password gate, security headers, and the UI fallback. The
 * real login against the database, and the cookies, are AuthenticationFlowTest.
 */
@WebMvcTest(controllers = AuthController.class, properties = "regbridge.security.login-attempts-per-minute=3")
@WithWebSecurity
@Import({ LoginRateLimiter.class, ClockConfig.class })
class WebSecurityTest {

	private static final String PROBLEM = "urn:regbridge:problem:";
	private static final UUID USER = UUID.fromString("17708d35-ebe2-5b24-afac-8dc575a1db47");
	private static final String LOGIN_JSON = "{\"email\":\"reviewer.a@regbridge.local\",\"password\":\"x\"}";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private LoginService loginService;

	@MockitoBean
	private ApiKeyAuthenticator apiKeys;

	@Test
	void loginWithoutTheCsrfTokenIs403AndNeverChecksThePassword() throws Exception {
		mvc.perform(post("/api/auth/login").with(from("10.0.0.1")).contentType(MediaType.APPLICATION_JSON)
						.content(LOGIN_JSON))
				.andExpect(status().isForbidden())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "csrf-invalid"));
		verifyNoInteractions(loginService);
	}

	@Test
	void aFailedLoginIs401LoginFailed() throws Exception {
		when(loginService.login("reviewer.a@regbridge.local", "x")).thenThrow(new LoginFailedException());
		mvc.perform(post("/api/auth/login").with(from("10.0.0.2")).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.type").value(PROBLEM + "login-failed"))
				.andExpect(jsonPath("$.detail").value("Email or password is wrong, or this account cannot log in right now."));
	}

	@Test
	void aSuccessfulLoginStoresTheUserInTheSession() throws Exception {
		AuthenticatedUser user = TestAuth.principal(USER, UserRole.reviewer);
		when(loginService.login("reviewer.a@regbridge.local", "x")).thenReturn(user);
		MvcResult result = mvc.perform(post("/api/auth/login").with(from("10.0.0.3")).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(USER.toString()))
				.andExpect(jsonPath("$.role").value("reviewer"))
				.andExpect(jsonPath("$.authenticatedBy").value("session"))
				.andReturn();
		// cookies and their rotation: AuthenticationFlowTest (real HTTP; MockMvc's csrf() swaps the repository)
		assertThat(result.getRequest().getSession(false)).isNotNull();
	}

	@Test
	void moreThanTheLimitOfLoginsPerMinuteFromOneAddressIs429WithRetryAfter() throws Exception {
		when(loginService.login(any(), any())).thenThrow(new LoginFailedException());
		for (int i = 0; i < 3; i++) {
			mvc.perform(post("/api/auth/login").with(from("10.0.0.4")).with(csrf())
							.contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
					.andExpect(status().isUnauthorized());
		}
		mvc.perform(post("/api/auth/login").with(from("10.0.0.4")).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
				.andExpect(status().isTooManyRequests())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "too-many-login-attempts"))
				.andExpect(header().exists("Retry-After"))
				.andExpect(jsonPath("$.retryAfterSeconds").isNumber());
		verify(loginService, times(3)).login(any(), any());
		// another address is not affected
		mvc.perform(post("/api/auth/login").with(from("10.0.0.5")).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void anonymousCallsToTheApiAre401ProblemDetails() throws Exception {
		mvc.perform(get("/api/auth/me"))
				.andExpect(status().isUnauthorized())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "unauthenticated"))
				.andExpect(jsonPath("$.instance").value("/api/auth/me"));
		mvc.perform(get("/api/mappings").header("X-User-Id", USER.toString()))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void meShowsTheLoggedInUser() throws Exception {
		mvc.perform(get("/api/auth/me").with(as(USER, UserRole.viewer)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.role").value("viewer"))
				.andExpect(jsonPath("$.mustChangePassword").value(false));
	}

	@Test
	void logoutIs204() throws Exception {
		mvc.perform(post("/api/auth/logout").with(as(USER, UserRole.viewer)).with(csrf()))
				.andExpect(status().isNoContent());
	}

	@Test
	void aTemporaryPasswordAllowsOnlyTheAuthEndpointsUntilChanged() throws Exception {
		AuthenticatedUser temporary = new AuthenticatedUser(USER, "new@example.in", "New", UserRole.reviewer, true,
				true, null);
		mvc.perform(get("/api/auth/me").with(authentication(TestAuth.token(temporary))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.mustChangePassword").value(true));
		mvc.perform(get("/api/mappings").with(authentication(TestAuth.token(temporary))))
				.andExpect(status().isForbidden())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "password-change-required"));
		mvc.perform(post("/api/auth/password").with(authentication(TestAuth.token(temporary))).with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"currentPassword\":\"Temp-0123456789ab\",\"newPassword\":\"my own new password\"}"))
				.andExpect(status().isNoContent());
		verify(loginService).changeOwnPassword(USER, "Temp-0123456789ab", "my own new password");
	}

	@Test
	void aWrongApiKeyIs401AtOnceEvenWithASession() throws Exception {
		when(apiKeys.authenticate("rbk_wrong")).thenReturn(Optional.empty());
		mvc.perform(get("/api/auth/me").header("X-API-Key", "rbk_wrong").with(as(USER, UserRole.admin)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.type").value(PROBLEM + "unauthenticated"))
				.andExpect(jsonPath("$.detail").value("The API key is invalid, expired or revoked."));
	}

	@Test
	void anApiKeyAuthenticatesTheServiceAccountWithoutCsrfButNeverForPasswordChanges() throws Exception {
		AuthenticatedUser service = new AuthenticatedUser(USER, "ai@x.in", "AI", UserRole.service, true, false,
				"demoaisvc001");
		when(apiKeys.authenticate("rbk_good")).thenReturn(Optional.of(service));
		mvc.perform(get("/api/auth/me").header("X-API-Key", "rbk_good"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.role").value("service"))
				.andExpect(jsonPath("$.authenticatedBy").value("api-key"));
		// no CSRF token, yet not csrf-invalid: the role rule answers (a service account has no password)
		mvc.perform(post("/api/auth/password").header("X-API-Key", "rbk_good")
						.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.type").value(PROBLEM + "access-denied"));
		verify(loginService, never()).changeOwnPassword(any(), any(), any());
	}

	@Test
	void adminPathsNeedTheAdminRole() throws Exception {
		mvc.perform(get("/api/admin/users").with(as(USER, UserRole.reviewer)))
				.andExpect(status().isForbidden())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value(PROBLEM + "access-denied"));
	}

	@Test
	void securityHeadersOnEveryResponse() throws Exception {
		mvc.perform(get("/api/auth/csrf"))
				.andExpect(header().string("Content-Security-Policy", SecurityConfig.CSP))
				.andExpect(header().string("Referrer-Policy", "no-referrer"))
				.andExpect(header().string("Permissions-Policy", SecurityConfig.PERMISSIONS_POLICY))
				.andExpect(header().string("X-Frame-Options", "DENY"))
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("Cache-Control", containsString("no-store")));
	}

	@Test
	void theUiIsServedWithIndexHtmlForClientRoutesButNeverForApiPaths() throws Exception {
		// "/" is Spring Boot's welcome-page forward, which MockMvc doesn't follow: AuthenticationFlowTest checks it
		mvc.perform(get("/mappings/123/history"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("TEST-SPA-INDEX")))
				.andExpect(header().string("Content-Security-Policy", SecurityConfig.CSP));
		mvc.perform(get("/app.js"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("test asset")));
		mvc.perform(get("/missing.js")).andExpect(status().isNotFound());
		// hashed build files are cached for a year, index.html is checked every time
		mvc.perform(get("/assets/app-0123abcd.js"))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "max-age=31536000, public, immutable"));
		mvc.perform(get("/reviews"))
				.andExpect(header().string("Cache-Control", "no-cache"));
		// an /api path without a rule is denied (deny by default), not answered with the UI
		mvc.perform(get("/api/no-such-endpoint").with(as(USER, UserRole.viewer)))
				.andExpect(status().isForbidden())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
	}

	private static RequestPostProcessor from(String address) {
		return request -> {
			request.setRemoteAddr(address);
			return request;
		};
	}
}
