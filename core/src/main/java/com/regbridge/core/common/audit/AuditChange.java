package com.regbridge.core.common.audit;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One changed field of an audit event, for the API description only: the histories send the audit log's JSON array
 * [{"field", "old", "new"}] unchanged (@JsonRawValue), and this record says what it contains. old and new are any JSON
 * value, exactly as stored (timestamps may carry the database's +05:30 offset).
 */
@Schema(name = "AuditChange")
public record AuditChange(String field, Object old, @JsonProperty("new") Object newValue) {
}
