package com.regbridge.core.security;

import com.regbridge.core.user.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DeferredCsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Logging in and out, who am I, and changing one's own password. POST /api/auth/logout is handled by Spring
 * Security's logout filter (204, session invalidated, cookie cleared). Every POST here needs the CSRF token,
 * login included (otherwise another site could log a browser into an account of the attacker's choosing).
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

	/** The logged-in user as the UI needs it. */
	public record Me(java.util.UUID id, String email, String displayName, UserRole role, boolean synthetic,
			boolean mustChangePassword, String authenticatedBy) {

		static Me of(AuthenticatedUser user) {
			return new Me(user.id(), user.email(), user.displayName(), user.role(), user.synthetic(),
					user.mustChangePassword(), user.apiKeyId() == null ? "session" : "api-key");
		}
	}

	public record LoginRequest(String email, String password) {
	}

	public record ChangePasswordRequest(String currentPassword, String newPassword) {
	}

	public record CsrfInfo(String headerName, String token) {
	}

	private final LoginService loginService;
	private final LoginRateLimiter rateLimiter;
	private final SessionAuthenticationStrategy sessionStrategy;
	private final SecurityContextRepository contextRepository;
	private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

	private final String sessionCookie;

	public AuthController(LoginService loginService, LoginRateLimiter rateLimiter,
			SessionAuthenticationStrategy sessionStrategy, SecurityContextRepository contextRepository,
			@Value(SecurityConfig.SESSION_COOKIE_SETTING) String sessionCookie) {
		this.sessionCookie = sessionCookie;
		this.loginService = loginService;
		this.rateLimiter = rateLimiter;
		this.sessionStrategy = sessionStrategy;
		this.contextRepository = contextRepository;
	}

	/**
	 * GET /api/auth/csrf: sets the XSRF-TOKEN cookie and returns the same value. Send it in the X-XSRF-TOKEN
	 * header on every POST, PUT, PATCH and DELETE. It changes at login: read the cookie (or call this) again.
	 */
	@GetMapping("/csrf")
	public CsrfInfo csrf(HttpServletRequest request) {
		DeferredCsrfToken deferred = (DeferredCsrfToken) request.getAttribute(DeferredCsrfToken.class.getName());
		CsrfToken token = deferred.get();
		return new CsrfInfo(token.getHeaderName(), token.getToken());
	}

	/**
	 * POST /api/auth/login, body {"email": "...", "password": "..."}: 200 with the user, a new session cookie and a
	 * new XSRF-TOKEN cookie; 401 login-failed for every kind of failure; 429 after too many attempts from this
	 * address.
	 */
	@PostMapping("/login")
	public Me login(@RequestBody(required = false) LoginRequest body, HttpServletRequest request,
			HttpServletResponse response) {
		long retryAfter = rateLimiter.tryAcquire(request.getRemoteAddr());
		if (retryAfter > 0) {
			throw new LoginRateLimitedException(retryAfter);
		}
		AuthenticatedUser user = loginService.login(body == null ? null : body.email(),
				body == null ? null : body.password());
		Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(user, null,
				user.authorities());
		sessionStrategy.onAuthentication(authentication, request, response);
		// the strategy replaced the CSRF token; reading it sets the new XSRF-TOKEN cookie in this response
		CsrfToken rotated = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
		if (rotated != null) {
			rotated.getToken();
		}
		SecurityContext context = contexts.createEmptyContext();
		context.setAuthentication(authentication);
		contexts.setContext(context);
		contextRepository.saveContext(context, request, response);
		return Me.of(user);
	}

	/** GET /api/auth/me: who is logged in (or which service account the API key belongs to). */
	@GetMapping("/me")
	public Me me(@AuthenticationPrincipal AuthenticatedUser user) {
		return Me.of(user);
	}

	/**
	 * POST /api/auth/password, body {"currentPassword": "...", "newPassword": "..."}: 204. Ends every session of the
	 * user, this one included: log in again with the new password. 403 current-password-incorrect (counts towards
	 * the lockout), 400 password-not-accepted. Only for people (SecurityConfig: an API key has no password).
	 */
	@PostMapping("/password")
	public ResponseEntity<Void> changePassword(@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody(required = false) ChangePasswordRequest body, HttpServletRequest request,
			HttpServletResponse response) {
		loginService.changeOwnPassword(user.id(), body == null ? null : body.currentPassword(),
				body == null ? null : body.newPassword());
		Authentication authentication = contexts.getContext().getAuthentication();
		new SecurityContextLogoutHandler().logout(request, response, authentication);
		new CookieClearingLogoutHandler(sessionCookie).logout(request, response, authentication);
		return ResponseEntity.noContent().build();
	}
}
