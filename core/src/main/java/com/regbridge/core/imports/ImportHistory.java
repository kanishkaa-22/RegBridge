package com.regbridge.core.imports;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonRawValue;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import com.regbridge.core.common.audit.AuditChange;

/** GET /api/imports/{id}/history: the batch's audit events, oldest first (its items are fixed at creation). */
public record ImportHistory(UUID batchId, List<Event> events) {

	/** @param changes JSON array [{"field","old","new"}], values exactly as stored */
	@Schema(name = "ImportHistoryEvent")
	public record Event(long auditId, String action, Instant at, ImportBatchDetail.Person actor, String summary,
			@ArraySchema(schema = @Schema(implementation = AuditChange.class)) @JsonRawValue String changes) {
	}
}
