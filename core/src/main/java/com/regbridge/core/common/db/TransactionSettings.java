package com.regbridge.core.common.db;

import java.time.Duration;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * PostgreSQL settings that apply to the current transaction only (set_config(..., true)).
 * Transaction-local matters: connections are pooled, and a session-wide setting would
 * leak to the next request that gets the same connection.
 */
@Component
public class TransactionSettings {

	private final EntityManager entityManager;

	public TransactionSettings(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** The audit trigger reads app.user_id and writes it to audit_log.actor_id. */
	public void auditActor(UUID userId) {
		set("app.user_id", userId.toString());
	}

	/** How long to wait for a row lock before failing (instead of hanging). */
	public void lockTimeout(Duration timeout) {
		set("lock_timeout", timeout.toMillis() + "ms");
	}

	private void set(String name, String value) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException(name + " must be set inside a transaction");
		}
		entityManager.createNativeQuery("select set_config(:name, :value, true)")
				.setParameter("name", name)
				.setParameter("value", value)
				.getSingleResult();
	}
}
