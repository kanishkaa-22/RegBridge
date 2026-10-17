package com.regbridge.core.user;

/** POST /api/admin/users: a person (admin, reviewer or viewer); the password is a temporary one, shown once. */
public record CreateUserRequest(String email, String displayName, UserRole role) {
}
