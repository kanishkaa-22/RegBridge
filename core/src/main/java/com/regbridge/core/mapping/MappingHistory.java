package com.regbridge.core.mapping;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonRawValue;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import com.regbridge.core.common.audit.AuditChange;

/**
 * GET /api/mappings/{id}/history: the mapping's state after its latest audit event, then every
 * event oldest first. Built only from audit_log, so a deleted mapping still has its history.
 */
public record MappingHistory(UUID mappingId, Current current, List<Event> events) {

	/** The mapping as recorded by its latest audit event (its old data, if that event is a DELETE). */
	@Schema(name = "MappingHistoryCurrent")
	public record Current(
			MappingStatus status,
			MappingOrigin origin,
			BigDecimal confidence,
			RequirementRef requirement,
			ArtifactRef artifact,
			Person createdBy,
			Person reviewer,
			Instant reviewedAt,
			String note,
			String comment,
			boolean deleted,
			boolean synthetic,
			long lastAuditId,
			UUID carriedForwardFrom,
			String rationale,
			List<String> flags,
			MappingQueueItem.SuggestionRef suggestion) {
	}

	@Schema(name = "MappingHistoryRequirementRef")
	public record RequirementRef(UUID id, String citation, String section) {
	}

	@Schema(name = "MappingHistoryArtifactRef")
	public record ArtifactRef(UUID id, String productCode, String code, Integer version) {
	}

	/** A user; name is null if the user no longer exists (audit rows outlive users). */
	@Schema(name = "MappingHistoryPerson")
	public record Person(UUID id, String name) {
	}

	/**
	 * One audit event.
	 *
	 * @param at      when it happened (UTC)
	 * @param actor   who did it, or null if no actor was recorded
	 * @param changes the changed fields, written as raw JSON exactly as the audit log stored them
	 *                (timestamps inside may carry the database's +05:30 offset)
	 */
	@Schema(name = "MappingHistoryEvent")
	public record Event(long auditId, String action, Instant at, Person actor, String summary,
			@ArraySchema(schema = @Schema(implementation = AuditChange.class)) @JsonRawValue String changes) {
	}
}
