package com.regbridge.core.admin;

import java.time.Instant;
import java.util.UUID;

/**
 * An API key as an admin sees it: never the secret or its hash. status: active, expired or revoked (revoked wins).
 */
public record ApiKeyItem(UUID id, String keyId, String label, UUID serviceAccountId, String serviceAccountName,
		String status, Instant createdAt, String createdByName, Instant expiresAt, Instant revokedAt,
		String revokedByName, boolean synthetic) {

	/** What the response to a new key carries besides the item: the full key, this once. */
	public record Created(ApiKeyItem key, String apiKey) {
	}
}
