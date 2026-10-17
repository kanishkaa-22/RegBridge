package com.regbridge.core.user;

import java.time.Instant;
import java.util.UUID;

/**
 * A user as an admin sees it: role, active, locked (a lockout still running), and the password state. Never the
 * password hash.
 */
public record UserAdminItem(UUID id, String email, String displayName, UserRole role, boolean active, boolean locked,
		Instant lockedUntil, int failedLoginCount, boolean mustChangePassword, Instant passwordChangedAt,
		Instant createdAt, boolean synthetic) {

	public static UserAdminItem of(UserAccount account, Instant now) {
		return new UserAdminItem(account.getId(), account.getEmail(), account.getDisplayName(), account.getRole(),
				account.isActive(), account.lockedAt(now), account.getLockedUntil(), account.getFailedLoginCount(),
				account.isMustChangePassword(), account.getPasswordChangedAt(), account.getCreatedAt(),
				account.isSynthetic());
	}
}
