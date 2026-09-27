package com.regbridge.core.common.auth;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 403: no way to identify the user, because the dev stand-in is off and there is no real login yet. */
public class DevAuthDisabledException extends ApiProblemException {

	public DevAuthDisabledException() {
		super(HttpStatus.FORBIDDEN, "user-identity-unavailable", "User identity unavailable",
				"This action needs a known user, but no authentication is configured. The "
						+ DevAuthUserIdResolver.HEADER
						+ " dev stand-in is disabled (regbridge.dev-auth.enabled=false).");
	}
}
