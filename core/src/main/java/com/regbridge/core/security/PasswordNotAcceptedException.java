package com.regbridge.core.security;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 400: the new password breaks a PasswordPolicy rule (the detail says which). */
public class PasswordNotAcceptedException extends ApiProblemException {

	public PasswordNotAcceptedException(String reason) {
		super(HttpStatus.BAD_REQUEST, "password-not-accepted", "Password not accepted", reason);
	}
}
