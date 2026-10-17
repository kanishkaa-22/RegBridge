package com.regbridge.core.user;

/** POST /api/admin/users/{id}/role. */
public record ChangeRoleRequest(UserRole role) {
}
