package com.regbridge.core.security;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import com.regbridge.core.admin.ApiKeyAdminService;
import com.regbridge.core.admin.RegulatorAdminService;
import com.regbridge.core.admin.UserAdminService;
import com.regbridge.core.admin.UserHistoryService;
import com.regbridge.core.applicability.ApplicabilityReadService;
import com.regbridge.core.applicability.ApplicabilityService;
import com.regbridge.core.artifact.ArtifactService;
import com.regbridge.core.artifact.ProductService;
import com.regbridge.core.common.time.ClockConfig;
import com.regbridge.core.coverage.CoverageService;
import com.regbridge.core.environment.EnvironmentService;
import com.regbridge.core.impact.ImpactService;
import com.regbridge.core.imports.DocumentService;
import com.regbridge.core.imports.ImportReadService;
import com.regbridge.core.imports.ImportService;
import com.regbridge.core.mapping.ManualMappingService;
import com.regbridge.core.mapping.MappingCarryForwardService;
import com.regbridge.core.mapping.MappingDecisionService;
import com.regbridge.core.mapping.MappingHistoryService;
import com.regbridge.core.mapping.MappingQueueService;
import com.regbridge.core.requirement.RegulationService;
import com.regbridge.core.requirement.RequirementService;
import com.regbridge.core.suggestion.SuggestionIntakeService;
import com.regbridge.core.suggestion.AiMetricsService;
import com.regbridge.core.suggestion.SuggestionReadService;
import com.regbridge.core.testsupport.TestAuth;
import com.regbridge.core.testsupport.WithWebSecurity;
import com.regbridge.core.training.TrainingExampleService;
import com.regbridge.core.user.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.UriTemplate;

/**
 * The role matrix, tested: every endpoint the app has (found in the handler mappings, so a new endpoint can't be
 * missed) x every kind of caller (anonymous, viewer, reviewer, admin, service). An allowed caller must reach the
 * controller (an interceptor records it; the services are mocks, so what happens after doesn't matter); any other
 * caller must be stopped before it: 401 unauthenticated for anonymous, 403 access-denied for a logged-in role.
 * <p>
 * The expected table below is written independently of AccessRules on purpose: it is the specification, and the
 * test fails when the rules, the endpoints and the table disagree.
 */
@WebMvcTest
@WithWebSecurity
@Import({ LoginRateLimiter.class, ClockConfig.class, SecurityMatrixTest.ReachedConfig.class })
class SecurityMatrixTest {

	private static final String PEOPLE = "viewer reviewer admin";
	private static final String PEOPLE_AND_SERVICE = PEOPLE + " service";
	private static final String REVIEWERS = "reviewer admin";
	private static final String ADMIN = "admin";
	private static final String SERVICE = "service";
	private static final String ANYONE = "anonymous " + PEOPLE_AND_SERVICE;

	/** The specification: endpoint -> callers allowed. */
	static final Map<String, String> EXPECTED = Map.ofEntries(
			entry("GET /api/auth/csrf", ANYONE),
			entry("GET /api/environment", ANYONE),
			entry("POST /api/auth/login", ANYONE),
			entry("GET /api/auth/me", PEOPLE_AND_SERVICE),
			entry("POST /api/auth/password", PEOPLE),
			entry("GET /api/products", PEOPLE_AND_SERVICE),
			entry("GET /api/products/{id}", PEOPLE),
			entry("GET /api/requirements", PEOPLE_AND_SERVICE),
			entry("GET /api/requirements/{id}", PEOPLE),
			entry("GET /api/artifacts", PEOPLE_AND_SERVICE),
			entry("GET /api/artifacts/{id}", PEOPLE),
			entry("GET /api/regulations", PEOPLE),
			entry("GET /api/regulations/{id}", PEOPLE),
			entry("GET /api/mappings", PEOPLE_AND_SERVICE),
			entry("GET /api/mappings/{id}", PEOPLE),
			entry("GET /api/mappings/{id}/history", PEOPLE),
			entry("POST /api/mappings", REVIEWERS),
			entry("POST /api/mappings/{id}/approve", REVIEWERS),
			entry("POST /api/mappings/{id}/reject", REVIEWERS),
			entry("POST /api/mappings/{id}/carry-forward", REVIEWERS),
			entry("GET /api/applicability", PEOPLE_AND_SERVICE),
			entry("GET /api/applicability/{id}", PEOPLE),
			entry("GET /api/applicability/{id}/history", PEOPLE),
			entry("POST /api/applicability", REVIEWERS),
			entry("POST /api/applicability/{id}/confirm", REVIEWERS),
			entry("POST /api/applicability/{id}/reject", REVIEWERS),
			entry("POST /api/applicability/{id}/withdraw", REVIEWERS),
			entry("POST /api/applicability/{id}/carry-forward", REVIEWERS),
			entry("GET /api/coverage", PEOPLE),
			entry("GET /api/coverage/summary", PEOPLE),
			entry("GET /api/impacts", PEOPLE),
			entry("GET /api/impacts/summary", PEOPLE),
			entry("POST /api/documents", REVIEWERS),
			entry("GET /api/documents/{id}", PEOPLE),
			entry("GET /api/documents/{id}/content", PEOPLE),
			entry("GET /api/documents/{id}/pages", PEOPLE_AND_SERVICE),
			entry("GET /api/documents/{id}/pages/{page}/image", PEOPLE),
			entry("GET /api/imports", PEOPLE),
			entry("GET /api/imports/{id}", PEOPLE),
			entry("GET /api/imports/{id}/history", PEOPLE),
			entry("POST /api/imports", REVIEWERS + " service"),
			entry("POST /api/imports/{id}/confirm", REVIEWERS),
			entry("POST /api/imports/{id}/reject", REVIEWERS),
			entry("POST /api/imports/{id}/cancel", REVIEWERS),
			entry("POST /api/suggestion-runs", SERVICE),
			entry("GET /api/suggestion-runs", PEOPLE_AND_SERVICE),
			entry("GET /api/suggestion-runs/{id}", PEOPLE_AND_SERVICE),
			entry("GET /api/ai-metrics", PEOPLE),
			entry("GET /api/training-examples", SERVICE),
			entry("GET /api/training-examples/not-applicable", SERVICE),
			entry("GET /api/admin/users", ADMIN),
			entry("GET /api/admin/users/{id}", ADMIN),
			entry("GET /api/admin/users/{id}/history", ADMIN),
			entry("POST /api/admin/users", ADMIN),
			entry("POST /api/admin/users/{id}/role", ADMIN),
			entry("POST /api/admin/users/{id}/deactivate", ADMIN),
			entry("POST /api/admin/users/{id}/reactivate", ADMIN),
			entry("POST /api/admin/users/{id}/reset-password", ADMIN),
			entry("POST /api/admin/users/{id}/unlock", ADMIN),
			entry("POST /api/admin/regulators", ADMIN),
			entry("POST /api/admin/service-accounts", ADMIN),
			entry("POST /api/admin/service-accounts/{id}/api-keys", ADMIN),
			entry("GET /api/admin/api-keys", ADMIN),
			entry("GET /api/admin/api-keys/{id}", ADMIN),
			entry("POST /api/admin/api-keys/{id}/revoke", ADMIN));

	private static final String REACHED = "securityMatrix.reachedController";
	private static final UUID CALLER = UUID.fromString("0e0e0e0e-0000-4000-8000-0000000000e0");
	private static final String ANY_ID = "6d6d6d6d-0000-4000-8000-00000000006d";

	/** Marks a request that got past the security filters to a controller method. */
	@TestConfiguration(proxyBeanMethods = false)
	static class ReachedConfig implements WebMvcConfigurer {

		@Override
		public void addInterceptors(InterceptorRegistry registry) {
			registry.addInterceptor(new HandlerInterceptor() {
				@Override
				public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
					request.setAttribute(REACHED, true);
					return true;
				}
			});
		}
	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private RequestMappingHandlerMapping handlerMapping;

	@MockitoBean private ApiKeyAdminService apiKeyAdminService;
	@MockitoBean private RegulatorAdminService regulatorAdminService;
	@MockitoBean private EnvironmentService environmentService;
	@MockitoBean private UserAdminService userAdminService;
	@MockitoBean private UserHistoryService userHistoryService;
	@MockitoBean private ApplicabilityService applicabilityService;
	@MockitoBean private ApplicabilityReadService applicabilityReadService;
	@MockitoBean private ArtifactService artifactService;
	@MockitoBean private ProductService productService;
	@MockitoBean private CoverageService coverageService;
	@MockitoBean private ImpactService impactService;
	@MockitoBean private DocumentService documentService;
	@MockitoBean private ImportService importService;
	@MockitoBean private ImportReadService importReadService;
	@MockitoBean private MappingQueueService mappingQueueService;
	@MockitoBean private MappingDecisionService mappingDecisionService;
	@MockitoBean private ManualMappingService manualMappingService;
	@MockitoBean private MappingHistoryService mappingHistoryService;
	@MockitoBean private MappingCarryForwardService mappingCarryForwardService;
	@MockitoBean private RegulationService regulationService;
	@MockitoBean private RequirementService requirementService;
	@MockitoBean private LoginService loginService;
	@MockitoBean private SuggestionIntakeService suggestionIntakeService;
	@MockitoBean private SuggestionReadService suggestionReadService;
	@MockitoBean private AiMetricsService aiMetricsService;
	@MockitoBean private TrainingExampleService trainingExampleService;

	@Test
	void everyEndpointIsInTheMatrixAndHasExactlyOneRule() {
		Set<String> endpoints = endpoints();
		assertThat(endpoints).as("endpoints without an entry in EXPECTED (add one)")
				.isSubsetOf(EXPECTED.keySet());
		assertThat(EXPECTED.keySet()).as("EXPECTED entries without an endpoint").isSubsetOf(endpoints);

		Set<String> rules = AccessRules.RULES.stream().map(rule -> rule.method().name() + " " + rule.pattern())
				.collect(Collectors.toCollection(TreeSet::new));
		assertThat(rules).as("one rule per endpoint (plus logout, which Spring Security's filter answers)")
				.hasSize(AccessRules.RULES.size())
				.isEqualTo(new TreeSet<>(union(endpoints, Set.of("POST /api/auth/logout"))));
		for (AccessRules.Rule rule : AccessRules.RULES) {
			String key = rule.method().name() + " " + rule.pattern();
			String expected = key.equals("POST /api/auth/logout") ? ANYONE : EXPECTED.get(key);
			assertThat(rule.allowed().stream().map(Enum::name).collect(Collectors.toSet())).as(key)
					.isEqualTo(Set.of(expected.split(" ")));
		}
	}

	@Test
	void everyEndpointAdmitsExactlyItsCallers() throws Exception {
		List<String> failures = new ArrayList<>();
		int checks = 0;
		for (String endpoint : new TreeSet<>(endpoints())) {
			Set<String> allowed = Set.of(EXPECTED.get(endpoint).split(" "));
			for (AccessRules.Caller caller : AccessRules.Caller.values()) {
				Outcome outcome = call(endpoint, caller);
				checks++;
				boolean shouldReach = allowed.contains(caller.name());
				String expected = shouldReach ? "reach the controller"
						: caller == AccessRules.Caller.anonymous ? "401 unauthenticated" : "403 access-denied";
				boolean ok = shouldReach ? outcome.reached()
						: !outcome.reached() && outcome.status() == (caller == AccessRules.Caller.anonymous ? 401 : 403)
								&& outcome.body().contains(caller == AccessRules.Caller.anonymous
										? "urn:regbridge:problem:unauthenticated" : "urn:regbridge:problem:access-denied");
				if (!ok) {
					failures.add("%s as %s: expected to %s, got %s".formatted(endpoint, caller, expected, outcome));
				}
			}
		}
		assertThat(failures).as("matrix violations").isEmpty();
		assertThat(checks).isEqualTo(EXPECTED.size() * AccessRules.Caller.values().length);
	}

	@Test
	void anUnlistedApiPathIsDeniedEvenForAnAdmin() throws Exception {
		assertThat(call("GET /api/not-an-endpoint", AccessRules.Caller.admin))
				.satisfies(outcome -> assertThat(outcome.status()).isEqualTo(403))
				.satisfies(outcome -> assertThat(outcome.reached()).isFalse());
		assertThat(call("DELETE /api/mappings/{id}", AccessRules.Caller.admin).status()).isEqualTo(403);
		assertThat(call("GET /api/not-an-endpoint", AccessRules.Caller.anonymous).status()).isEqualTo(401);
	}

	// ---------------------------------------------------------------------------------------------------------

	private record Outcome(boolean reached, int status, String body) {

		@Override
		public String toString() {
			return reached ? "reached the controller (status " + status + ")" : status + " " + body;
		}
	}

	/** "GET /api/x/{id}" as this caller, with a CSRF token (so only the role decides). */
	private Outcome call(String endpoint, AccessRules.Caller caller) throws Exception {
		String[] parts = endpoint.split(" ", 2);
		UriTemplate template = new UriTemplate(parts[1]);
		// a page number is a number; every other variable is an id
		String path = template.expand(template.getVariableNames().stream()
				.map(name -> name.equals("page") ? (Object) "1" : ANY_ID).toArray()).toString();
		AbstractMockHttpServletRequestBuilder<?> builder = parts[1].equals("/api/documents")
				? multipart(path)
				: request(HttpMethod.valueOf(parts[0]), path);
		if (!parts[0].equals("GET") && !parts[1].equals("/api/documents")) {
			builder.contentType(MediaType.APPLICATION_JSON).content("{}");
		}
		builder.with(csrf());
		builder.with(caller == AccessRules.Caller.anonymous ? anonymous()
				: TestAuth.as(CALLER, UserRole.valueOf(caller.name())));
		MockHttpServletRequest[] sent = new MockHttpServletRequest[1];
		builder.with(request -> {
			sent[0] = request;
			return request;
		});
		try {
			MvcResult result = mvc.perform(builder).andReturn();
			return new Outcome(result.getRequest().getAttribute(REACHED) != null, result.getResponse().getStatus(),
					result.getResponse().getContentAsString());
		}
		catch (Exception ex) {
			// a mocked service returned null and the controller failed: it was reached
			return new Outcome(sent[0] != null && sent[0].getAttribute(REACHED) != null, 500, ex.toString());
		}
	}

	/** Every API endpoint the app has, as "METHOD /pattern". */
	private Set<String> endpoints() {
		Set<String> endpoints = new HashSet<>();
		for (Map.Entry<RequestMappingInfo, HandlerMethod> mapping : handlerMapping.getHandlerMethods().entrySet()) {
			RequestMappingInfo info = mapping.getKey();
			for (String pattern : info.getPatternValues()) {
				if (!pattern.startsWith("/api/")) {
					continue;
				}
				assertThat(info.getMethodsCondition().getMethods()).as(pattern + " must name its HTTP method")
						.isNotEmpty();
				info.getMethodsCondition().getMethods().forEach(method -> endpoints.add(method.name() + " " + pattern));
			}
		}
		return endpoints;
	}

	private static Set<String> union(Set<String> a, Set<String> b) {
		Set<String> union = new HashSet<>(a);
		union.addAll(b);
		return union;
	}
}
