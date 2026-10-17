package com.regbridge.core.admin;

/** Request bodies of the service-account and API-key endpoints. */
public final class ApiKeyRequests {

	private ApiKeyRequests() {
	}

	/** POST /api/admin/service-accounts. */
	public record CreateServiceAccount(String email, String displayName) {
	}

	/** POST /api/admin/service-accounts/{id}/api-keys; validDays default 180, 1 to 365. */
	public record CreateApiKey(String label, Integer validDays) {
	}
}
