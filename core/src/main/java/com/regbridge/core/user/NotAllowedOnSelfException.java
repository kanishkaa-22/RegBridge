package com.regbridge.core.user;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 403: an admin action that may not target the admin themselves (deactivate, reset password). */
public class NotAllowedOnSelfException extends ApiProblemException {

	public NotAllowedOnSelfException(String detail) {
		super(HttpStatus.FORBIDDEN, "not-allowed-on-self", "Not allowed on yourself", detail);
	}
}
