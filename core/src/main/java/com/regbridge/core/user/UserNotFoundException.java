package com.regbridge.core.user;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 404: no user with this id (the acting user, or the user an admin action names). */
public class UserNotFoundException extends ApiProblemException {

	public UserNotFoundException(UUID userId) {
		super(HttpStatus.NOT_FOUND, "user-not-found", "User not found", "No user with id " + userId + ".");
		property("userId", userId);
	}
}
