package com.regbridge.core.mapping;

/** Mirrors the PostgreSQL enum mapping_origin (lowercase to match the database labels). */
public enum MappingOrigin {
	manual, ai_suggested, imported
}
