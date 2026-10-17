package com.regbridge.core.admin;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.imports.DataKind;
import com.regbridge.core.security.PasswordPolicy;
import com.regbridge.core.security.SessionTerminator;
import com.regbridge.core.user.CreateUserRequest;
import com.regbridge.core.user.LastActiveAdminException;
import com.regbridge.core.user.NotAllowedOnSelfException;
import com.regbridge.core.user.UserAccount;
import com.regbridge.core.user.UserAccounts;
import com.regbridge.core.user.UserAdminItem;
import com.regbridge.core.user.UserAlreadyExistsException;
import com.regbridge.core.user.UserNotFoundException;
import com.regbridge.core.user.UserRole;
import com.regbridge.core.user.UserStateConflictException;
import com.regbridge.core.user.UserWithTemporaryPassword;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * User management by an admin (the web layer allows only admins; every change sets the admin as the audit actor).
 * <ul>
 * <li>Users are never deleted: deactivate instead (history and decisions keep their author).</li>
 * <li>New users and reset passwords get a temporary password, returned once, that must be changed at the first
 * login. A new user takes the database's data kind (synthetic in regbridge_dev, real in regbridge).</li>
 * <li>A password reset, a role change and a deactivation end the user's sessions once the change commits.</li>
 * <li>An admin can't deactivate themselves or reset their own password (they use POST /api/auth/password), and
 * nobody can demote or deactivate the last active admin (also refused by the V9 trigger).</li>
 * </ul>
 */
@Service
public class UserAdminService {

	static final SortOptions SORT = SortOptions.of("u.id",
			List.of(SortOptions.key("email", "lower(u.email)"), SortOptions.key("displayName", "u.displayName"),
					SortOptions.key("role", "u.role"), SortOptions.key("createdAt", "u.createdAt")),
			Sort.by("email"));

	/** Something@something.something, no spaces; the real check is that the person can log in with it. */
	static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
	static final int MAX_EMAIL = 254;
	static final int MAX_DISPLAY_NAME = 100;
	static final Set<UserRole> PERSON_ROLES = Set.of(UserRole.admin, UserRole.reviewer, UserRole.viewer);

	private static final Logger log = LoggerFactory.getLogger(UserAdminService.class);

	private final UserAccounts accounts;
	private final PasswordEncoder encoder;
	private final TransactionSettings transactionSettings;
	private final SessionTerminator sessions;
	private final DataKind dataKind;
	private final Clock clock;

	public UserAdminService(UserAccounts accounts, PasswordEncoder encoder, TransactionSettings transactionSettings,
			SessionTerminator sessions, DataKind dataKind, Clock clock) {
		this.accounts = accounts;
		this.encoder = encoder;
		this.transactionSettings = transactionSettings;
		this.sessions = sessions;
		this.dataKind = dataKind;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public PageResponse<UserAdminItem> list(UserRole role, Boolean active, Pageable pageable) {
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		return PageResponse.of(accounts.list(role, active, clock.instant(), sort, pageable), sort.applied());
	}

	@Transactional(readOnly = true)
	public UserAdminItem get(UUID id) {
		return accounts.item(id, clock.instant()).orElseThrow(() -> new UserNotFoundException(id));
	}

	@Transactional
	public UserWithTemporaryPassword create(UUID adminId, CreateUserRequest body) {
		if (body == null) {
			throw new InvalidInputException("Body {\"email\", \"displayName\", \"role\"} is required.");
		}
		String email = validEmail(body.email());
		String displayName = validDisplayName(body.displayName());
		if (body.role() == null) {
			throw new InvalidInputException("Field 'role' is required: admin, reviewer or viewer.");
		}
		if (!PERSON_ROLES.contains(body.role())) {
			throw new InvalidInputException("Role '%s' is not for people; use admin, reviewer or viewer "
					+ "(service accounts: POST /api/admin/service-accounts).".formatted(body.role()));
		}
		transactionSettings.auditActor(adminId);
		if (accounts.emailExists(email)) {
			throw new UserAlreadyExistsException(email);
		}
		Instant now = clock.instant();
		String temporary = PasswordPolicy.temporaryPassword();
		UserAccount account = UserAccount.create(email, displayName, body.role(), !dataKind.real(),
				encoder.encode(temporary), true, now);
		accounts.add(account);
		log.info("Admin {} created user {} ({})", adminId, account.getId(), body.role());
		return new UserWithTemporaryPassword(UserAdminItem.of(account, now), temporary);
	}

	@Transactional
	public UserAdminItem changeRole(UUID adminId, UUID userId, UserRole role) {
		if (role == null) {
			throw new InvalidInputException("Field 'role' is required: admin, reviewer or viewer.");
		}
		if (!PERSON_ROLES.contains(role)) {
			throw new InvalidInputException("Role '%s' is not for people; use admin, reviewer or viewer.".formatted(role));
		}
		transactionSettings.auditActor(adminId);
		Locked locked = lockForAdminChange(userId);
		UserAccount account = locked.account();
		if (account.getRole() == UserRole.service) {
			throw UserStateConflictException.serviceAccountRoleFixed(userId);
		}
		if (account.getRole() == role) {
			return UserAdminItem.of(account, clock.instant());
		}
		locked.requireAnotherActiveAdminIfLosingOne(role, account.isActive());
		account.changeRole(role);
		sessions.endSessionsAfterCommit(userId);
		log.info("Admin {} changed the role of user {} to {}", adminId, userId, role);
		return UserAdminItem.of(account, clock.instant());
	}

	@Transactional
	public UserAdminItem deactivate(UUID adminId, UUID userId) {
		if (adminId.equals(userId)) {
			throw new NotAllowedOnSelfException("You cannot deactivate yourself; another admin can.");
		}
		transactionSettings.auditActor(adminId);
		Locked locked = lockForAdminChange(userId);
		UserAccount account = locked.account();
		if (!account.isActive()) {
			throw UserStateConflictException.alreadyInactive(userId);
		}
		locked.requireAnotherActiveAdminIfLosingOne(account.getRole(), false);
		account.setActive(false);
		sessions.endSessionsAfterCommit(userId);
		log.info("Admin {} deactivated user {}", adminId, userId);
		return UserAdminItem.of(account, clock.instant());
	}

	@Transactional
	public UserAdminItem reactivate(UUID adminId, UUID userId) {
		transactionSettings.auditActor(adminId);
		UserAccount account = accounts.findForUpdate(userId).orElseThrow(() -> new UserNotFoundException(userId));
		if (account.isActive()) {
			throw UserStateConflictException.alreadyActive(userId);
		}
		account.setActive(true);
		log.info("Admin {} reactivated user {}", adminId, userId);
		return UserAdminItem.of(account, clock.instant());
	}

	@Transactional
	public UserWithTemporaryPassword resetPassword(UUID adminId, UUID userId) {
		if (adminId.equals(userId)) {
			throw new NotAllowedOnSelfException("Change your own password with POST /api/auth/password.");
		}
		transactionSettings.auditActor(adminId);
		UserAccount account = accounts.findForUpdate(userId).orElseThrow(() -> new UserNotFoundException(userId));
		if (account.getRole() == UserRole.service) {
			throw UserStateConflictException.serviceAccountHasNoPassword(userId);
		}
		Instant now = clock.instant();
		String temporary = PasswordPolicy.temporaryPassword();
		account.setPassword(encoder.encode(temporary), true, now);
		sessions.endSessionsAfterCommit(userId);
		log.info("Admin {} reset the password of user {}", adminId, userId);
		return new UserWithTemporaryPassword(UserAdminItem.of(account, now), temporary);
	}

	/** Ends a lockout early (and resets the failure count). Allowed on anyone, also when not locked. */
	@Transactional
	public UserAdminItem unlock(UUID adminId, UUID userId) {
		transactionSettings.auditActor(adminId);
		UserAccount account = accounts.findForUpdate(userId).orElseThrow(() -> new UserNotFoundException(userId));
		account.unlock();
		log.info("Admin {} unlocked user {}", adminId, userId);
		return UserAdminItem.of(account, clock.instant());
	}

	/** The user to change, and the active admins of their data kind, all locked. */
	private record Locked(UserAccount account, List<UUID> activeAdmins) {

		/** Demoting or deactivating an active admin needs another active admin (of the same data kind). */
		void requireAnotherActiveAdminIfLosingOne(UserRole newRole, boolean newActive) {
			boolean losesAnAdmin = account.getRole() == UserRole.admin && account.isActive()
					&& !(newRole == UserRole.admin && newActive);
			if (losesAnAdmin && activeAdmins.stream().allMatch(id -> id.equals(account.getId()))) {
				throw new LastActiveAdminException(account.getId());
			}
		}
	}

	/**
	 * For role changes and deactivations: locks every active admin of the user's data kind (in id order), then the
	 * user. Always in this order, so two such changes can't deadlock; and two admins demoting each other at the same
	 * moment can't both succeed (the second sees the first's change once it gets the locks).
	 */
	private Locked lockForAdminChange(UUID userId) {
		boolean synthetic = accounts.syntheticOf(userId).orElseThrow(() -> new UserNotFoundException(userId));
		List<UUID> activeAdmins = accounts.lockActiveAdmins(synthetic);
		UserAccount account = accounts.findForUpdate(userId).orElseThrow(() -> new UserNotFoundException(userId));
		return new Locked(account, activeAdmins);
	}

	static String validEmail(String email) {
		if (email == null || email.isBlank()) {
			throw new InvalidInputException("Field 'email' is required.");
		}
		String stripped = email.strip().toLowerCase(Locale.ROOT);
		if (stripped.length() > MAX_EMAIL || !EMAIL.matcher(stripped).matches()) {
			throw new InvalidInputException("Field 'email' must be an email address (at most %d characters); got '%s'."
					.formatted(MAX_EMAIL, email));
		}
		return stripped;
	}

	static String validDisplayName(String displayName) {
		if (displayName == null || displayName.isBlank()) {
			throw new InvalidInputException("Field 'displayName' is required.");
		}
		String stripped = displayName.strip();
		if (stripped.length() > MAX_DISPLAY_NAME) {
			throw new InvalidInputException("Field 'displayName' has at most %d characters.".formatted(MAX_DISPLAY_NAME));
		}
		return stripped;
	}
}
