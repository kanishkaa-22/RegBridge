package com.regbridge.core.user;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 403: only an active service account (the AI service) may submit suggestions or read training examples. */
public class NotAServiceAccountException extends ApiProblemException {

	public NotAServiceAccountException(AppUser user, String detail) {
		super(HttpStatus.FORBIDDEN, "not-a-service-account", "Not a service account", detail);
		property("userId", user.getId());
	}
}
