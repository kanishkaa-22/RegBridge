package com.regbridge.core.security;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Ends a user's sessions: after a password change or reset, a role change, a deactivation or a lockout. The
 * registry marks them expired; the next request on such a session gets 401 (ConcurrentSessionFilter) and the
 * session is invalidated. Called inside the transaction that made the change, it acts only once that commits.
 */
@Component
public class SessionTerminator {

	private static final Logger log = LoggerFactory.getLogger(SessionTerminator.class);

	private final SessionRegistry registry;

	public SessionTerminator(SessionRegistry registry) {
		this.registry = registry;
	}

	public void endSessionsAfterCommit(UUID userId) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			throw new IllegalStateException("endSessionsAfterCommit needs a transaction");
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				endSessions(userId);
			}
		});
	}

	/** Returns how many sessions were ended. */
	public int endSessions(UUID userId) {
		int ended = 0;
		for (Object principal : registry.getAllPrincipals()) {
			if (principal instanceof AuthenticatedUser user && user.id().equals(userId)) {
				for (SessionInformation session : registry.getAllSessions(principal, false)) {
					session.expireNow();
					ended++;
				}
			}
		}
		if (ended > 0) {
			log.info("Ended {} session(s) of user {}", ended, userId);
		}
		return ended;
	}

	/** Number of live sessions of the user (for tests and diagnostics). */
	public int activeSessions(UUID userId) {
		int count = 0;
		for (Object principal : registry.getAllPrincipals()) {
			if (principal instanceof AuthenticatedUser user && user.id().equals(userId)) {
				count += registry.getAllSessions(principal, false).size();
			}
		}
		return count;
	}
}
