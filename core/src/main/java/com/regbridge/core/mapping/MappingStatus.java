package com.regbridge.core.mapping;

/** Mirrors the PostgreSQL enum mapping_status (lowercase to match the database labels). */
public enum MappingStatus {
	pending, approved, rejected
}
