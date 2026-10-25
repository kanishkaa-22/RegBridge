package com.regbridge.core.environment;

/**
 * GET /api/environment: which environment this instance is, for the badge on every page (the login page too).
 *
 * @param dataKind from the database itself (regbridge.data_kind), never from the app's settings
 * @param otherEnvironmentUrl the other instance's address for "Switch environment" (one logs in there separately),
 *        null when none is configured
 * @param singleOperator true when fewer than two active people can review (reviewer or admin): maker-checker stays
 *        on, so whatever needs a second reviewer can't be confirmed here. Shown to logged-in people only; null for
 *        anyone else (an anonymous caller or a service account)
 */
public record AppEnvironment(
		EnvironmentKind dataKind,
		String otherEnvironmentUrl,
		Boolean singleOperator,
		boolean synthetic) {
}
