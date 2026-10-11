package com.regbridge.core.mapping;

/**
 * Mirrors the PostgreSQL enum mapping_origin (lowercase to match the database labels).
 * carried_forward (V6): proposed again by a reviewer on the newest wording or artifact version,
 * linked to the earlier approved mapping (carriedForwardFrom).
 */
public enum MappingOrigin {
	manual, ai_suggested, imported, carried_forward
}
