package com.regbridge.core.security;

import java.io.IOException;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * A user who logged in with a temporary password (must_change_password) can only see who they are, change the
 * password, get a CSRF token and log out; every other API request is 403 password-change-required. Not a bean, for
 * the same reason as ApiKeyAuthenticationFilter.
 */
public class PasswordChangeRequiredFilter extends OncePerRequestFilter {

	static final Set<String> ALLOWED = Set.of("/api/auth/me", "/api/auth/password", "/api/auth/csrf",
			"/api/auth/logout", "/api/auth/login");

	private final SecurityProblems problems;

	public PasswordChangeRequiredFilter(SecurityProblems problems) {
		this.problems = problems;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		String path = request.getRequestURI().substring(request.getContextPath().length());
		if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user
				&& user.mustChangePassword() && path.startsWith("/api/") && !ALLOWED.contains(path)) {
			problems.write(request, response, HttpStatus.FORBIDDEN, "password-change-required",
					"Password change required",
					"You logged in with a temporary password. Set your own first: POST /api/auth/password.");
			return;
		}
		chain.doFilter(request, response);
	}
}
