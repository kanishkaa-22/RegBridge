package com.regbridge.core.admin;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonRawValue;
import com.regbridge.core.common.audit.AuditChange;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * GET /api/admin/users/{id}/history: who changed what on a user account and when, oldest first, from audit_log
 * (password and key hashes are never in the audit log).
 */
public record UserHistory(UUID userId, List<Event> events) {

	/** A user; name is null if the user no longer exists (audit rows outlive users). */
	@Schema(name = "UserHistoryPerson")
	public record Person(UUID id, String name) {
	}

	/**
	 * One audit event.
	 *
	 * @param kind    what happened, for the UI: created, role_changed, deactivated, reactivated, password_reset,
	 *                password_changed, wrong_password, locked, unlocked, login_after_failures, updated, deleted
	 * @param actor   who did it, or null if no actor was recorded (a failed login: nobody is logged in yet)
	 * @param changes JSON array [{"field","old","new"}], values exactly as stored
	 */
	@Schema(name = "UserHistoryEvent")
	public record Event(long auditId, String action, String kind, Instant at, Person actor, String summary,
			@ArraySchema(schema = @Schema(implementation = AuditChange.class)) @JsonRawValue String changes) {
	}
}
