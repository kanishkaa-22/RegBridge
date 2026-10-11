package com.regbridge.core.mapping;

/** Body of POST /api/mappings/{id}/carry-forward: an optional note (at most 2000 characters). */
public record CarryForwardRequest(String note) {
}
