package com.regbridge.core.user;

/**
 * Values of the CHECK constraint on app_user.role (a text column, not a PostgreSQL enum).
 * Constants are lowercase so they match the stored values exactly.
 */
public enum UserRole {
	admin, reviewer, viewer
}
