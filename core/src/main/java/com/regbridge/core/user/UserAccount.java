package com.regbridge.core.user;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;

/**
 * A user's account with its credentials (app_user): for login, password changes and user management only.
 * Everything else reads the immutable {@link AppUser}. @DynamicUpdate: an UPDATE names only the changed columns,
 * so the V1/V9 triggers on is_synthetic and password_hash fire only when those really change.
 */
@Entity
@DynamicUpdate
@Table(name = "app_user")
public class UserAccount {

	@Id
	@Column(name = "id", updatable = false)
	private UUID id;

	@Column(name = "email", nullable = false, updatable = false)
	private String email;

	@Column(name = "display_name", nullable = false)
	private String displayName;

	@Enumerated(EnumType.STRING)
	@Column(name = "role", nullable = false)
	private UserRole role;

	@Column(name = "is_active", nullable = false)
	private boolean active;

	@Column(name = "is_synthetic", nullable = false, updatable = false)
	private boolean synthetic;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "password_hash")
	private String passwordHash;

	@Column(name = "password_changed_at")
	private Instant passwordChangedAt;

	@Column(name = "must_change_password", nullable = false)
	private boolean mustChangePassword;

	@Column(name = "failed_login_count", nullable = false)
	private int failedLoginCount;

	@Column(name = "locked_until")
	private Instant lockedUntil;

	protected UserAccount() {
	}

	/** A new person; a service account (no password) when passwordHash is null and role is service. */
	public static UserAccount create(String email, String displayName, UserRole role, boolean synthetic,
			String passwordHash, boolean mustChangePassword, Instant now) {
		UserAccount account = new UserAccount();
		account.id = UUID.randomUUID();
		account.email = email;
		account.displayName = displayName;
		account.role = role;
		account.active = true;
		account.synthetic = synthetic;
		account.createdAt = micros(now);
		account.passwordHash = passwordHash;
		account.passwordChangedAt = passwordHash == null ? null : micros(now);
		account.mustChangePassword = mustChangePassword;
		return account;
	}

	public boolean lockedAt(Instant now) {
		return lockedUntil != null && lockedUntil.isAfter(now);
	}

	/** One more wrong password; the maxFailures-th locks the account for lockout. Returns true if it locked now. */
	public boolean recordFailedLogin(Instant now, int maxFailures, Duration lockout) {
		failedLoginCount++;
		if (failedLoginCount >= maxFailures) {
			failedLoginCount = 0;
			lockedUntil = micros(now.plus(lockout));
			return true;
		}
		return false;
	}

	/** A successful login: the failure count starts again (no UPDATE if nothing changes: dirty checking). */
	public void recordSuccessfulLogin() {
		unlock();
	}

	/** A new password: set by the user themselves (mustChange false) or a temporary one from an admin (true). */
	public void setPassword(String newHash, boolean mustChange, Instant now) {
		passwordHash = newHash;
		passwordChangedAt = micros(now);
		mustChangePassword = mustChange;
		unlock();
	}

	public void unlock() {
		failedLoginCount = 0;
		lockedUntil = null;
	}

	public void changeRole(UserRole newRole) {
		role = newRole;
	}

	public void setActive(boolean value) {
		active = value;
	}

	/** PostgreSQL keeps microseconds: the value returned now equals the one read back later. */
	private static Instant micros(Instant instant) {
		return instant.truncatedTo(ChronoUnit.MICROS);
	}

	public UUID getId() { return id; }
	public String getEmail() { return email; }
	public String getDisplayName() { return displayName; }
	public UserRole getRole() { return role; }
	public boolean isActive() { return active; }
	public boolean isSynthetic() { return synthetic; }
	public Instant getCreatedAt() { return createdAt; }
	public String getPasswordHash() { return passwordHash; }
	public Instant getPasswordChangedAt() { return passwordChangedAt; }
	public boolean isMustChangePassword() { return mustChangePassword; }
	public int getFailedLoginCount() { return failedLoginCount; }
	public Instant getLockedUntil() { return lockedUntil; }
}
