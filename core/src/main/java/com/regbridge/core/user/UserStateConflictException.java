package com.regbridge.core.user;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: the user is already in the requested state, or a service account rule (no password, fixed role). */
public class UserStateConflictException extends ApiProblemException {

	private UserStateConflictException(String type, String title, String detail, UUID userId) {
		super(HttpStatus.CONFLICT, type, title, detail);
		property("userId", userId);
	}

	public static UserStateConflictException alreadyActive(UUID userId) {
		return new UserStateConflictException("already-active", "Already active", "The user is already active.", userId);
	}

	public static UserStateConflictException alreadyInactive(UUID userId) {
		return new UserStateConflictException("already-inactive", "Already inactive", "The user is already inactive.",
				userId);
	}

	public static UserStateConflictException serviceAccountHasNoPassword(UUID userId) {
		return new UserStateConflictException("service-account-has-no-password", "Service account has no password",
				"A service account authenticates with an API key, never with a password.", userId);
	}

	public static UserStateConflictException serviceAccountRoleFixed(UUID userId) {
		return new UserStateConflictException("service-account-role-fixed", "Service account role is fixed",
				"A service account stays a service account; create a person instead.", userId);
	}
}
