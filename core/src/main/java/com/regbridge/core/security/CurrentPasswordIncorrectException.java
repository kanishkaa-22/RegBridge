package com.regbridge.core.security;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 403: a password change with the wrong current password. Counts as a failed login (lockout). */
public class CurrentPasswordIncorrectException extends ApiProblemException {

	public CurrentPasswordIncorrectException() {
		super(HttpStatus.FORBIDDEN, "current-password-incorrect", "Current password incorrect",
				"The current password is wrong.");
	}
}
