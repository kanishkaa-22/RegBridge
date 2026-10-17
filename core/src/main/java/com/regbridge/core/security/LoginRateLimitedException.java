package com.regbridge.core.security;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 429: too many login attempts from this address in the last minute. The response also has Retry-After. */
public class LoginRateLimitedException extends ApiProblemException {

	private final long retryAfterSeconds;

	public LoginRateLimitedException(long retryAfterSeconds) {
		super(HttpStatus.TOO_MANY_REQUESTS, "too-many-login-attempts", "Too many login attempts",
				"Too many login attempts from this address. Try again in %d seconds.".formatted(retryAfterSeconds));
		this.retryAfterSeconds = retryAfterSeconds;
		property("retryAfterSeconds", retryAfterSeconds);
		header("Retry-After", Long.toString(retryAfterSeconds));
	}

	public long getRetryAfterSeconds() {
		return retryAfterSeconds;
	}
}
