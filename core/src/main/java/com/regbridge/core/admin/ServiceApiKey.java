package com.regbridge.core.admin;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;

/**
 * A service account's API key (V9 service_api_key): the public key id and the SHA-256 of the secret, never the
 * secret. Only the revocation can change, once (V9 trigger).
 */
@Entity
@DynamicUpdate
@Table(name = "service_api_key")
public class ServiceApiKey {

	@Id
	@Column(name = "id", updatable = false)
	private UUID id;

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "key_id", nullable = false, updatable = false)
	private String keyId;

	@Column(name = "key_hash", nullable = false, updatable = false)
	private String keyHash;

	@Column(name = "label", nullable = false, updatable = false)
	private String label;

	@Column(name = "created_by", updatable = false)
	private UUID createdBy;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "expires_at", updatable = false)
	private Instant expiresAt;

	@Column(name = "revoked_at")
	private Instant revokedAt;

	@Column(name = "revoked_by")
	private UUID revokedBy;

	@Column(name = "is_synthetic", nullable = false, updatable = false)
	private boolean synthetic;

	protected ServiceApiKey() {
	}

	static ServiceApiKey create(UUID userId, String keyId, String keyHash, String label, UUID createdBy, Instant now,
			Instant expiresAt, boolean synthetic) {
		ServiceApiKey key = new ServiceApiKey();
		key.id = UUID.randomUUID();
		key.userId = userId;
		key.keyId = keyId;
		key.keyHash = keyHash;
		key.label = label;
		key.createdBy = createdBy;
		key.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		key.expiresAt = expiresAt.truncatedTo(ChronoUnit.MICROS);
		key.synthetic = synthetic;
		return key;
	}

	void revoke(UUID adminId, Instant now) {
		revokedAt = now.truncatedTo(ChronoUnit.MICROS);
		revokedBy = adminId;
	}

	public UUID getId() { return id; }
	public UUID getUserId() { return userId; }
	public String getKeyId() { return keyId; }
	public String getLabel() { return label; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getExpiresAt() { return expiresAt; }
	public Instant getRevokedAt() { return revokedAt; }
	public boolean isSynthetic() { return synthetic; }
}
