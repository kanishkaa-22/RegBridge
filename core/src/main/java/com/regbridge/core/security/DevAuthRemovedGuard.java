package com.regbridge.core.security;

import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The dev-only X-User-Id stand-in is gone. So that an old local config can't make anyone believe it still works,
 * the app refuses to start while any regbridge.dev-auth.* setting exists (in any property source, including
 * environment variables such as REGBRIDGE_DEVAUTH_ENABLED). X-User-Id itself is ignored; without a session or an
 * API key a request is 401.
 */
@Component
public class DevAuthRemovedGuard {

	static final String PREFIX = "regbridge.dev-auth";

	public DevAuthRemovedGuard(Environment environment) {
		check(environment);
	}

	static void check(Environment environment) {
		if (present(Binder.get(environment))) {
			throw new IllegalStateException("A " + PREFIX + ".* setting is present, but dev auth (X-User-Id) has been "
					+ "removed: people log in (POST /api/auth/login), services send X-API-Key. Remove the setting "
					+ "(e.g. from core/config/application-local.yml) and start again.");
		}
	}

	/** Any nested setting (regbridge.dev-auth.enabled=...) or a value for the prefix itself. */
	private static boolean present(Binder binder) {
		try {
			if (binder.bind(PREFIX, Bindable.mapOf(String.class, Object.class)).map(map -> !map.isEmpty()).orElse(false)) {
				return true;
			}
		}
		catch (BindException ex) {
			return true;
		}
		return binder.bind(PREFIX, String.class).isBound();
	}
}
