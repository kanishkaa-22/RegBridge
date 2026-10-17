package com.regbridge.core.user;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: another user already has this email (ignoring case). */
public class UserAlreadyExistsException extends ApiProblemException {

	public UserAlreadyExistsException(String email) {
		super(HttpStatus.CONFLICT, "user-already-exists", "User already exists",
				"A user with email '%s' already exists (emails are compared ignoring case).".formatted(email));
		property("email", email);
	}
}
