package com.regbridge.core.security;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/**
 * 401 for every failed login, whatever the reason (unknown email, wrong password, locked, inactive, service
 * account, synthetic user on real data): the answer never tells whether an account exists. The reason is logged.
 */
public class LoginFailedException extends ApiProblemException {

	public LoginFailedException() {
		super(HttpStatus.UNAUTHORIZED, "login-failed", "Login failed",
				"Email or password is wrong, or this account cannot log in right now.");
	}
}
