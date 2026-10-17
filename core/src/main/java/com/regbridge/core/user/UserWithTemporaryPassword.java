package com.regbridge.core.user;

/**
 * A created user or a reset password: the temporary password is in this response only (never stored in plain
 * text, never shown again). The user must change it at the first login.
 */
public record UserWithTemporaryPassword(UserAdminItem user, String temporaryPassword) {
}
