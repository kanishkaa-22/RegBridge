package com.regbridge.core.user;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 404: the acting user does not exist. */
public class UserNotFoundException extends ApiProblemException {

	public UserNotFoundException(UUID userId) {
		super(HttpStatus.NOT_FOUND, "user-not-found", "User not found",
				"No user with id " + userId + " (from X-User-Id).");
		property("userId", userId);
	}
}
