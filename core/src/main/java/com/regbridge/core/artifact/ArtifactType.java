package com.regbridge.core.artifact;

/**
 * Mirrors the PostgreSQL enum artifact_type. Constants are lowercase because
 * EnumType.STRING stores name(), which must equal the database label.
 */
public enum ArtifactType {
	form, rule, rate, guideline
}
