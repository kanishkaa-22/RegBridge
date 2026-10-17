package com.regbridge.core.testsupport;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import java.util.UUID;

import com.regbridge.core.security.AuthenticatedUser;
import com.regbridge.core.user.UserRole;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * MockMvc requests as a logged-in user: .with(as(USER, UserRole.reviewer)).with(csrf()). The principal is the same
 * type the real login puts in the session; the controllers pass its id to the (mocked) services.
 */
public final class TestAuth {

	private TestAuth() {
	}

	public static RequestPostProcessor as(UUID id, UserRole role) {
		return authentication(token(principal(id, role)));
	}

	public static AuthenticatedUser principal(UUID id, UserRole role) {
		return new AuthenticatedUser(id, role.name() + "-" + id + "@test.local", "Test " + role, role, true, false,
				role == UserRole.service ? "testservice01" : null);
	}

	public static UsernamePasswordAuthenticationToken token(AuthenticatedUser user) {
		return UsernamePasswordAuthenticationToken.authenticated(user, null, user.authorities());
	}
}
