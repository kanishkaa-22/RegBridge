package com.regbridge.core.security;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import com.regbridge.core.common.web.ApiProblemException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.session.SessionInformationExpiredStrategy;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Problem Details (RFC 9457) for the errors the security filters answer before any controller runs, in the same
 * shape as ApiExceptionHandler's: 401 unauthenticated, 403 access-denied / csrf-invalid / password-change-required.
 */
@Component
public class SecurityProblems {

	private final ObjectMapper json;

	public SecurityProblems(ObjectMapper json) {
		this.json = json;
	}

	/** No (valid) session or API key. */
	public AuthenticationEntryPoint entryPoint() {
		return (request, response, ex) -> write(request, response, HttpStatus.UNAUTHORIZED, "unauthenticated",
				"Authentication required", "Log in first (POST /api/auth/login), or send a valid X-API-Key.");
	}

	/** Logged in but not allowed; a missing or wrong CSRF token is its own type. */
	public AccessDeniedHandler accessDeniedHandler() {
		return (request, response, ex) -> {
			if (ex instanceof CsrfException) {
				write(request, response, HttpStatus.FORBIDDEN, "csrf-invalid", "CSRF token missing or invalid",
						"Send the XSRF-TOKEN cookie's value in the X-XSRF-TOKEN header (GET /api/auth/csrf sets it).");
			}
			else {
				write(request, response, HttpStatus.FORBIDDEN, "access-denied", "Access denied",
						"Your role does not allow this request.");
			}
		};
	}

	/** The session was ended by a password change or reset, a role change or a deactivation. */
	public SessionInformationExpiredStrategy sessionEnded() {
		return event -> write(event.getRequest(), event.getResponse(), HttpStatus.UNAUTHORIZED, "unauthenticated",
				"Authentication required",
				"Your session was ended because your password, role or account changed. Log in again.");
	}

	public void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String type,
			String title, String detail) throws IOException {
		// a plain map in ProblemDetail's member order: no dependency on how the mapper treats ProblemDetail
		Map<String, Object> problem = new LinkedHashMap<>();
		problem.put("type", ApiProblemException.TYPE_PREFIX + type);
		problem.put("title", title);
		problem.put("status", status.value());
		problem.put("detail", detail);
		problem.put("instance", request.getRequestURI());
		response.setStatus(status.value());
		// same Content-Type as the controllers' errors; the bytes are UTF-8 (JSON's only encoding, RFC 8259)
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.getOutputStream().write(json.writeValueAsBytes(problem));
	}
}
