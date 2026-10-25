package com.regbridge.core.security;

import java.util.List;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.RegisterSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.header.writers.ContentSecurityPolicyHeaderWriter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.session.ConcurrentSessionFilter;
import org.springframework.security.web.session.HttpSessionEventPublisher;

/**
 * Who may call what, and how they prove who they are.
 * <ul>
 * <li>People: POST /api/auth/login (email + password) starts a server-side session; the session cookie
 * (REGBRIDGE_SESSION, or per environment REGBRIDGE_SESSION_COOKIE, e.g. REGBRIDGE_SESSION_REAL) is HttpOnly, Secure, SameSite=Lax, idle timeout 30 minutes (application.yml); the session id changes at login.
 * Sessions are in memory and listed in a SessionRegistry, so a user's sessions can be ended at once.</li>
 * <li>Services: X-API-Key on every request, no session.</li>
 * <li>CSRF for cookie-authenticated requests (the SPA pattern): the XSRF-TOKEN cookie (readable by the page) is
 * sent back in the X-XSRF-TOKEN header; the token changes at login. Requests with X-API-Key carry no cookies, so a
 * browser can't forge them and they need no token.</li>
 * <li>The UI is served from the same origin (Spring Boot in the demo, the Vite proxy in development), so the
 * cookies, CSRF and the CSP 'self' work the same way in both.</li>
 * <li>Errors are Problem Details (SecurityProblems). The X-User-Id header of the old dev stand-in means nothing.</li>
 * </ul>
 * Who may call which endpoint: AccessRules (one rule per endpoint, deny by default).
 */
@Configuration
public class SecurityConfig {

	/** The session cookie's name: server.servlet.session.cookie.name (application.yml), this unless configured. */
	public static final String SESSION_COOKIE_SETTING = "${server.servlet.session.cookie.name:REGBRIDGE_SESSION}";
	static final String CSP = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
			+ "font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; "
			+ "frame-ancestors 'none'";
	/**
	 * Swagger UI's own bundle inserts a style element; on its pages only, inline styles are allowed (scripts stay
	 * 'self'). The docs are for logged-in people only, and the app's pages keep the strict policy.
	 */
	static final String SWAGGER_CSP = CSP.replace("style-src 'self'", "style-src 'self' 'unsafe-inline'");
	static final String PERMISSIONS_POLICY = "camera=(), microphone=(), geolocation=(), payment=(), usb=()";

	private static final RequestMatcher SWAGGER_UI = PathPatternRequestMatcher.withDefaults().matcher("/swagger-ui/**");

	@Bean
	SecurityFilterChain api(HttpSecurity http, SecurityProblems problems, CookieCsrfTokenRepository csrfTokens,
			SecurityContextRepository contextRepository, SessionRegistry sessionRegistry,
			ApiKeyAuthenticator apiKeys, @Value(SESSION_COOKIE_SETTING) String sessionCookie) throws Exception {
		http
				.securityContext(context -> context.securityContextRepository(contextRepository))
				.sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
				.requestCache(cache -> cache.disable())
				.httpBasic(basic -> basic.disable())
				.formLogin(form -> form.disable())
				.csrf(csrf -> csrf.spa()
						.csrfTokenRepository(csrfTokens)
						.ignoringRequestMatchers(request -> request.getHeader(ApiKeys.HEADER) != null))
				.logout(logout -> logout.logoutUrl("/api/auth/logout")
						.logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT))
						.deleteCookies(sessionCookie))
				.headers(headers -> headers
						.addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(new NegatedRequestMatcher(SWAGGER_UI),
								new ContentSecurityPolicyHeaderWriter(CSP)))
						.addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(SWAGGER_UI,
								new ContentSecurityPolicyHeaderWriter(SWAGGER_CSP)))
						.referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
						.permissionsPolicyHeader(permissions -> permissions.policy(PERMISSIONS_POLICY)))
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint(problems.entryPoint())
						.accessDeniedHandler(problems.accessDeniedHandler()))
				.addFilterAt(new ConcurrentSessionFilter(sessionRegistry, problems.sessionEnded()),
						ConcurrentSessionFilter.class)
				.addFilterBefore(new ApiKeyAuthenticationFilter(apiKeys, problems), AnonymousAuthenticationFilter.class)
				.addFilterAfter(new PasswordChangeRequiredFilter(problems), AnonymousAuthenticationFilter.class)
				.authorizeHttpRequests(requests -> {
					requests.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
					AccessRules.apply(requests);
				});
		return http.build();
	}

	/**
	 * New passwords: BCrypt, cost regbridge.security.bcrypt-cost (12; tests use 10, the lowest the V9 CHECK
	 * accepts). Hashes with another cost (the seed's 10) still verify.
	 */
	@Bean
	PasswordEncoder passwordEncoder(@Value("${regbridge.security.bcrypt-cost:12}") int cost) {
		if (cost < 10 || cost > 31) {
			throw new IllegalArgumentException("regbridge.security.bcrypt-cost must be 10 to 31 (V9 CHECK); got " + cost);
		}
		return new BCryptPasswordEncoder(cost);
	}

	/** XSRF-TOKEN: readable by the page (not HttpOnly), Secure, SameSite=Lax, for the whole site. */
	@Bean
	CookieCsrfTokenRepository csrfTokenRepository() {
		CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
		repository.setCookiePath("/");
		repository.setCookieCustomizer(cookie -> cookie.secure(true).sameSite("Lax"));
		return repository;
	}

	@Bean
	SecurityContextRepository securityContextRepository() {
		return new DelegatingSecurityContextRepository(new RequestAttributeSecurityContextRepository(),
				new HttpSessionSecurityContextRepository());
	}

	@Bean
	SessionRegistry sessionRegistry() {
		return new SessionRegistryImpl();
	}

	/** Tells the registry when a session ends (logout, timeout), so it doesn't keep dead entries. */
	@Bean
	HttpSessionEventPublisher httpSessionEventPublisher() {
		return new HttpSessionEventPublisher();
	}

	/** At login: a new session id (no fixation), the session in the registry, a new CSRF token. */
	@Bean
	SessionAuthenticationStrategy loginSessionStrategy(SessionRegistry sessionRegistry,
			CookieCsrfTokenRepository csrfTokens) {
		return new CompositeSessionAuthenticationStrategy(List.of(new ChangeSessionIdAuthenticationStrategy(),
				new RegisterSessionAuthenticationStrategy(sessionRegistry), new CsrfAuthenticationStrategy(csrfTokens)));
	}
}
