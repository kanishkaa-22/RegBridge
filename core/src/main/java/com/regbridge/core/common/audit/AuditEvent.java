package com.regbridge.core.common.audit;

import java.time.Instant;
import java.util.UUID;

/**
 * One audit_log row as read by {@link AuditQueries}.
 *
 * @param actorName display name of the actor, or null if there was no actor or the user no longer exists
 * @param oldData   the row before the change (jsonb text), null for INSERT
 * @param newData   the row after the change (jsonb text), null for DELETE
 * @param changes   JSON array [{"field","old","new"}] of the fields that changed, values as stored
 */
public record AuditEvent(
		long auditId,
		String action,
		Instant changedAt,
		UUID actorId,
		String actorName,
		String oldData,
		String newData,
		String changes) {
}
