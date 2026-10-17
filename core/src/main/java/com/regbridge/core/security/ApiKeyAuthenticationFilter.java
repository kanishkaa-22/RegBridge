package com.regbridge.core.security;

import java.io.IOException;
import java.util.Optional;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Service accounts: a request with an X-API-Key header is authenticated by that key alone, for this request only
 * (nothing is stored in a session; a session cookie on the same request is ignored). A key that doesn't work is a
 * 401 at once, never a fall-back to anonymous. Not a Spring bean on purpose: as a bean, Spring Boot would also
 * register it as a servlet filter and run it twice.
 */
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

	private final ApiKeyAuthenticator authenticator;
	private final SecurityProblems problems;
	private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

	public ApiKeyAuthenticationFilter(ApiKeyAuthenticator authenticator, SecurityProblems problems) {
		this.authenticator = authenticator;
		this.problems = problems;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String key = request.getHeader(ApiKeys.HEADER);
		if (key == null) {
			chain.doFilter(request, response);
			return;
		}
		Optional<AuthenticatedUser> service = authenticator.authenticate(key);
		if (service.isEmpty()) {
			problems.write(request, response, HttpStatus.UNAUTHORIZED, "unauthenticated", "Authentication required",
					"The API key is invalid, expired or revoked.");
			return;
		}
		SecurityContext context = contexts.createEmptyContext();
		context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(service.get(), null,
				service.get().authorities()));
		contexts.setContext(context);
		chain.doFilter(request, response);
	}
}
