package com.regbridge.core.security;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/**
 * The role matrix: every API endpoint with the callers allowed to call it. Deny by default: an /api path that is
 * not listed here is refused (401 anonymous, 403 otherwise), so a new endpoint is closed until it gets a rule (and
 * SecurityMatrixTest fails until it is in the test's own table). The services still check roles for writes
 * (ReviewerAccess, ServiceAccess) and the database refuses what a role must never do (V3, V5, V8 triggers).
 * <ul>
 * <li>People read everything except training data; reviewers and admins review; only admins manage users and
 * keys. Audit histories (who did what) are for people only: viewers are typically auditors.</li>
 * <li>The service account submits suggestions, reads its training data and the five lists it matches against
 * (products, requirements, artifacts, mappings, applicability), and nothing else.</li>
 * </ul>
 * OpenApiConfig shows the same rule in each operation's description.
 */
public final class AccessRules {

	/** Who calls: nobody logged in, or a user with one role. */
	public enum Caller {
		anonymous, viewer, reviewer, admin, service
	}

	/** One endpoint (method + Spring path pattern) and who may call it. */
	public record Rule(HttpMethod method, String pattern, Set<Caller> allowed) {

		boolean anyone() {
			return allowed.contains(Caller.anonymous);
		}

		/** For the API docs, e.g. "viewer, reviewer, admin". */
		public String describe() {
			if (anyone()) {
				return "anyone (no login needed)";
			}
			return allowed.stream().map(Caller::name).collect(Collectors.joining(", "));
		}
	}

	static final Set<Caller> ANYONE = EnumSet.allOf(Caller.class);
	static final Set<Caller> LOGGED_IN = EnumSet.of(Caller.viewer, Caller.reviewer, Caller.admin, Caller.service);
	static final Set<Caller> PEOPLE = EnumSet.of(Caller.viewer, Caller.reviewer, Caller.admin);
	static final Set<Caller> PEOPLE_AND_SERVICE = LOGGED_IN;
	static final Set<Caller> REVIEWERS = EnumSet.of(Caller.reviewer, Caller.admin);
	/** Makers of import batches: reviewers, and the AI service (its batches are ai_suggested; V14). */
	static final Set<Caller> REVIEWERS_AND_SERVICE = EnumSet.of(Caller.reviewer, Caller.admin, Caller.service);
	static final Set<Caller> ADMINS = EnumSet.of(Caller.admin);
	static final Set<Caller> SERVICE = EnumSet.of(Caller.service);

	/** The API docs (springdoc): logged-in people only. */
	static final List<String> DOCS = List.of("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**");

	public static final List<Rule> RULES = List.of(
			// authentication
			get("/api/auth/csrf", ANYONE),
			get("/api/environment", ANYONE),
			post("/api/auth/login", ANYONE),
			post("/api/auth/logout", ANYONE),
			get("/api/auth/me", LOGGED_IN),
			post("/api/auth/password", PEOPLE),
			// browse (the service reads the five lists it matches against)
			get("/api/products", PEOPLE_AND_SERVICE),
			get("/api/products/{id}", PEOPLE),
			get("/api/requirements", PEOPLE_AND_SERVICE),
			get("/api/requirements/{id}", PEOPLE),
			get("/api/artifacts", PEOPLE_AND_SERVICE),
			get("/api/artifacts/{id}", PEOPLE),
			get("/api/regulations", PEOPLE),
			get("/api/regulations/{id}", PEOPLE),
			// mappings
			get("/api/mappings", PEOPLE_AND_SERVICE),
			get("/api/mappings/{id}", PEOPLE),
			get("/api/mappings/{id}/history", PEOPLE),
			post("/api/mappings", REVIEWERS),
			post("/api/mappings/{id}/approve", REVIEWERS),
			post("/api/mappings/{id}/reject", REVIEWERS),
			post("/api/mappings/{id}/carry-forward", REVIEWERS),
			// applicability
			get("/api/applicability", PEOPLE_AND_SERVICE),
			get("/api/applicability/{id}", PEOPLE),
			get("/api/applicability/{id}/history", PEOPLE),
			post("/api/applicability", REVIEWERS),
			post("/api/applicability/{id}/confirm", REVIEWERS),
			post("/api/applicability/{id}/reject", REVIEWERS),
			post("/api/applicability/{id}/withdraw", REVIEWERS),
			post("/api/applicability/{id}/carry-forward", REVIEWERS),
			// reports
			get("/api/coverage", PEOPLE),
			get("/api/coverage/summary", PEOPLE),
			get("/api/impacts", PEOPLE),
			get("/api/impacts/summary", PEOPLE),
			// regulation import
			post("/api/documents", REVIEWERS),
			get("/api/documents/{id}", PEOPLE),
			get("/api/documents/{id}/content", PEOPLE),
			get("/api/documents/{id}/pages", PEOPLE_AND_SERVICE),
			get("/api/documents/{id}/pages/{page}/image", PEOPLE),
			get("/api/imports", PEOPLE),
			get("/api/imports/{id}", PEOPLE),
			get("/api/imports/{id}/history", PEOPLE),
			post("/api/imports", REVIEWERS_AND_SERVICE),
			post("/api/imports/{id}/confirm", REVIEWERS),
			post("/api/imports/{id}/reject", REVIEWERS),
			post("/api/imports/{id}/cancel", REVIEWERS),
			// the AI service
			post("/api/suggestion-runs", SERVICE),
			get("/api/suggestion-runs", PEOPLE_AND_SERVICE),
			get("/api/suggestion-runs/{id}", PEOPLE_AND_SERVICE),
			get("/api/ai-metrics", PEOPLE),
			get("/api/training-examples", SERVICE),
			get("/api/training-examples/not-applicable", SERVICE),
			// administration
			get("/api/admin/users", ADMINS),
			get("/api/admin/users/{id}", ADMINS),
			get("/api/admin/users/{id}/history", ADMINS),
			post("/api/admin/users", ADMINS),
			post("/api/admin/users/{id}/role", ADMINS),
			post("/api/admin/users/{id}/deactivate", ADMINS),
			post("/api/admin/users/{id}/reactivate", ADMINS),
			post("/api/admin/users/{id}/reset-password", ADMINS),
			post("/api/admin/users/{id}/unlock", ADMINS),
			post("/api/admin/regulators", ADMINS),
			post("/api/admin/service-accounts", ADMINS),
			post("/api/admin/service-accounts/{id}/api-keys", ADMINS),
			get("/api/admin/api-keys", ADMINS),
			get("/api/admin/api-keys/{id}", ADMINS),
			post("/api/admin/api-keys/{id}/revoke", ADMINS));

	private AccessRules() {
	}

	/** Every rule, then the docs for people, then deny the rest of /api; everything else (the UI) is open. */
	static void apply(AuthorizeHttpRequestsConfigurer<?>.AuthorizationManagerRequestMatcherRegistry registry) {
		for (Rule rule : RULES) {
			AuthorizeHttpRequestsConfigurer<?>.AuthorizedUrl url = registry.requestMatchers(rule.method(), rule.pattern());
			if (rule.anyone()) {
				url.permitAll();
			}
			else {
				url.hasAnyRole(roles(rule.allowed()));
			}
		}
		registry.requestMatchers(HttpMethod.GET, DOCS.toArray(String[]::new)).hasAnyRole(roles(PEOPLE));
		registry.requestMatchers("/api/**", "/v3/**").denyAll();
		registry.anyRequest().permitAll();
	}

	public static Optional<Rule> find(HttpMethod method, String pattern) {
		return RULES.stream().filter(rule -> rule.method().equals(method) && rule.pattern().equals(pattern)).findFirst();
	}

	private static String[] roles(Set<Caller> callers) {
		return callers.stream().filter(caller -> caller != Caller.anonymous).map(Caller::name).toArray(String[]::new);
	}

	private static Rule get(String pattern, Set<Caller> allowed) {
		return new Rule(HttpMethod.GET, pattern, Collections.unmodifiableSet(EnumSet.copyOf(allowed)));
	}

	private static Rule post(String pattern, Set<Caller> allowed) {
		return new Rule(HttpMethod.POST, pattern, Collections.unmodifiableSet(EnumSet.copyOf(allowed)));
	}
}
