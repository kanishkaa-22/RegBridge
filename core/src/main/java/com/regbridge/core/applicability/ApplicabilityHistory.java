package com.regbridge.core.applicability;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonRawValue;
import com.regbridge.core.applicability.ApplicabilityItem.Person;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import com.regbridge.core.common.audit.AuditChange;

/**
 * GET /api/applicability/{id}/history: every audit event of one applicability record, oldest first.
 * Built only from audit_log. The current state is GET /api/applicability/{id}.
 */
public record ApplicabilityHistory(UUID decisionId, List<Event> events) {

	/**
	 * @param actor   who made the change; null if no actor was recorded
	 * @param changes JSON array [{"field","old","new"}], values exactly as stored
	 */
	@Schema(name = "ApplicabilityHistoryEvent")
	public record Event(long auditId, String action, Instant at, Person actor, String summary,
			@ArraySchema(schema = @Schema(implementation = AuditChange.class)) @JsonRawValue String changes) {
	}
}
