package com.regbridge.core.common.auth;

import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * DEV-ONLY stand-in for authentication until Spring Security is added: the caller says who
 * they are in the X-User-Id header, and nothing checks it. Therefore it only works when
 * regbridge.dev-auth.enabled=true (default false, set in local config only). When disabled,
 * the header is ignored and every write that needs a user is refused.
 */
@Component
public class DevAuthUserIdResolver {

	public static final String HEADER = "X-User-Id";

	private static final Logger log = LoggerFactory.getLogger(DevAuthUserIdResolver.class);

	private final boolean enabled;

	public DevAuthUserIdResolver(@Value("${regbridge.dev-auth.enabled:false}") boolean enabled) {
		this.enabled = enabled;
		if (enabled) {
			log.warn("DEV AUTH ENABLED: the {} header is trusted without authentication. "
					+ "Never enable this outside local development.", HEADER);
		}
	}

	/** Returns the acting user's id from the header value, or throws a Problem Details error. */
	public UUID resolve(String headerValue) {
		if (!enabled) {
			throw new DevAuthDisabledException();
		}
		if (headerValue == null || headerValue.isBlank()) {
			throw new InvalidInputException("Header '" + HEADER + "' is required.");
		}
		try {
			return UUID.fromString(headerValue.strip());
		}
		catch (IllegalArgumentException ex) {
			throw new InvalidInputException("Header '" + HEADER + "' must be a UUID; got '" + headerValue + "'.");
		}
	}
}
