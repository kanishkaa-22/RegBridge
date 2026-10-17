package com.regbridge.core.security;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.imports.DataKind;
import com.regbridge.core.user.UserRole;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Checks an X-API-Key: the key exists, its secret's hash matches, it is neither expired nor revoked, and it
 * belongs to an active service account. A synthetic key never works where the database holds real data. One
 * statement per request (two for a synthetic key, which also reads the data kind).
 */
@Service
public class ApiKeyAuthenticator {

	private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthenticator.class);

	private final EntityManager entityManager;
	private final DataKind dataKind;
	private final Clock clock;

	public ApiKeyAuthenticator(EntityManager entityManager, DataKind dataKind, Clock clock) {
		this.entityManager = entityManager;
		this.dataKind = dataKind;
		this.clock = clock;
	}

	/** The service account, or empty if the key doesn't work (the reason is logged, never returned). */
	@Transactional(readOnly = true)
	public Optional<AuthenticatedUser> authenticate(String headerValue) {
		ApiKeys.Parsed parsed = ApiKeys.parse(headerValue);
		if (parsed == null) {
			return refuse("not in the key format", null);
		}
		List<?> rows = entityManager.createNativeQuery("""
				select k.key_hash as key_hash, k.expires_at as expires_at, k.revoked_at as revoked_at,
				       u.id as user_id, u.email as email, u.display_name as display_name, u.role as role,
				       u.is_active as is_active, u.is_synthetic as is_synthetic
				from service_api_key k join app_user u on u.id = k.user_id
				where k.key_id = :keyId
				""")
				.unwrap(NativeQuery.class)
				.addScalar("key_hash", StandardBasicTypes.STRING)
				.addScalar("expires_at", StandardBasicTypes.INSTANT)
				.addScalar("revoked_at", StandardBasicTypes.INSTANT)
				.addScalar("user_id", StandardBasicTypes.UUID)
				.addScalar("email", StandardBasicTypes.STRING)
				.addScalar("display_name", StandardBasicTypes.STRING)
				.addScalar("role", StandardBasicTypes.STRING)
				.addScalar("is_active", StandardBasicTypes.BOOLEAN)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN)
				.setParameter("keyId", parsed.keyId())
				.getResultList();
		String secretHash = ApiKeys.hash(parsed.secret());
		if (rows.isEmpty()) {
			return refuse("unknown key id", parsed.keyId());
		}
		Object[] row = (Object[]) rows.getFirst();
		Instant now = clock.instant();
		if (!ApiKeys.sameHash((String) row[0], secretHash)) {
			return refuse("wrong secret", parsed.keyId());
		}
		if (row[2] != null) {
			return refuse("revoked", parsed.keyId());
		}
		if (row[1] != null && !((Instant) row[1]).isAfter(now)) {
			return refuse("expired", parsed.keyId());
		}
		UserRole role = UserRole.valueOf((String) row[6]);
		if (role != UserRole.service || !(Boolean) row[7]) {
			return refuse("owner is not an active service account", parsed.keyId());
		}
		boolean synthetic = (Boolean) row[8];
		if (synthetic && dataKind.real()) {
			return refuse("synthetic key in a database that holds real data", parsed.keyId());
		}
		return Optional.of(new AuthenticatedUser((UUID) row[3], (String) row[4], (String) row[5], role, synthetic,
				false, parsed.keyId()));
	}

	private static Optional<AuthenticatedUser> refuse(String reason, String keyId) {
		log.info("API key refused: {}{}", reason, keyId == null ? "" : " (key id " + keyId + ")");
		return Optional.empty();
	}
}
