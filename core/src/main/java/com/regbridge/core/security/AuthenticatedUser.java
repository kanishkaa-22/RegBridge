package com.regbridge.core.security;

import java.io.Serializable;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.user.UserRole;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * Who is calling: a person logged in with a session, or a service account with an API key. Stored in the
 * session as the principal, so it is a snapshot from login time; anything that changes it (password, role,
 * deactivation) ends the user's sessions (SessionTerminator). Services still check the database for writes.
 *
 * @param apiKeyId the public id of the API key used, null for a person's session
 */
public record AuthenticatedUser(UUID id, String email, String displayName, UserRole role, boolean synthetic,
		boolean mustChangePassword, String apiKeyId) implements Serializable {

	/** Spring Security role names: ROLE_admin, ROLE_reviewer, ROLE_viewer, ROLE_service. */
	public List<GrantedAuthority> authorities() {
		return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
	}
}
