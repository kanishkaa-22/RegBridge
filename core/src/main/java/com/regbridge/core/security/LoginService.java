package com.regbridge.core.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.imports.DataKind;
import com.regbridge.core.user.UserAccount;
import com.regbridge.core.user.UserAccounts;
import com.regbridge.core.user.UserRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Checks an email and password, and a user's own password change.
 * <ul>
 * <li>Every failure is the same 401 (LoginFailedException); unknown emails and accounts without a password still
 * get a BCrypt check against a dummy hash, so the response time doesn't tell whether an account exists.</li>
 * <li>Lockout: after max-failed-logins wrong passwords in a row the account is locked for lockout-duration: new
 * logins are refused, but sessions already open stay (anyone can type wrong passwords for someone else's email,
 * and that must not log the real user out). Attempts while locked are refused without counting. A successful
 * login resets the count.</li>
 * <li>Failures commit (noRollbackFor), so the count survives the 401.</li>
 * <li>A synthetic account can never log in where the database holds real data.</li>
 * </ul>
 */
@Service
public class LoginService {

	private static final Logger log = LoggerFactory.getLogger(LoginService.class);

	private final UserAccounts accounts;
	private final PasswordEncoder encoder;
	private final DataKind dataKind;
	private final TransactionSettings transactionSettings;
	private final SessionTerminator sessions;
	private final Clock clock;
	private final int maxFailures;
	private final Duration lockout;
	private final String dummyHash;

	public LoginService(UserAccounts accounts, PasswordEncoder encoder, DataKind dataKind,
			TransactionSettings transactionSettings, SessionTerminator sessions, Clock clock,
			@Value("${regbridge.security.max-failed-logins:5}") int maxFailures,
			@Value("${regbridge.security.lockout-duration:15m}") Duration lockout) {
		this.accounts = accounts;
		this.encoder = encoder;
		this.dataKind = dataKind;
		this.transactionSettings = transactionSettings;
		this.sessions = sessions;
		this.clock = clock;
		this.maxFailures = maxFailures;
		this.lockout = lockout;
		this.dummyHash = encoder.encode(UUID.randomUUID().toString());
	}

	@Transactional(noRollbackFor = LoginFailedException.class)
	public AuthenticatedUser login(String email, String password) {
		String givenPassword = password == null ? "" : password;
		Optional<UserAccount> found = email == null || email.isBlank() ? Optional.empty()
				: accounts.findByEmailForUpdate(email.strip());
		if (found.isEmpty()) {
			encoder.matches(givenPassword, dummyHash);
			return fail("unknown email", null);
		}
		UserAccount account = found.get();
		Instant now = clock.instant();
		if (account.getPasswordHash() == null || account.getRole() == UserRole.service) {
			encoder.matches(givenPassword, dummyHash);
			return fail("account has no password (service account or not set up)", account);
		}
		boolean passwordOk = encoder.matches(givenPassword, account.getPasswordHash());
		if (account.lockedAt(now)) {
			return fail("locked until " + account.getLockedUntil(), account);
		}
		if (!account.isActive()) {
			return fail("inactive", account);
		}
		if (account.isSynthetic() && dataKind.real()) {
			return fail("synthetic account in a database that holds real data", account);
		}
		if (!passwordOk) {
			wrongPassword(account, now);
			return fail("wrong password", account);
		}
		transactionSettings.auditActor(account.getId());
		account.recordSuccessfulLogin();
		return principal(account);
	}

	/**
	 * The logged-in user changes their own password. A wrong current password counts as a failed login. Afterwards
	 * all the user's sessions end (this one too: the client logs in again with the new password).
	 */
	@Transactional(noRollbackFor = CurrentPasswordIncorrectException.class)
	public void changeOwnPassword(UUID userId, String currentPassword, String newPassword) {
		UserAccount account = accounts.findForUpdate(userId)
				.filter(a -> a.getPasswordHash() != null && a.isActive())
				.orElseThrow(LoginFailedException::new);
		Instant now = clock.instant();
		transactionSettings.auditActor(userId);
		if (currentPassword == null || !encoder.matches(currentPassword, account.getPasswordHash())) {
			wrongPassword(account, now);
			throw new CurrentPasswordIncorrectException();
		}
		String problem = PasswordPolicy.problem(newPassword, account.getEmail());
		if (problem != null) {
			throw new PasswordNotAcceptedException(problem);
		}
		if (encoder.matches(newPassword, account.getPasswordHash())) {
			throw new PasswordNotAcceptedException("The new password must differ from the current one.");
		}
		account.setPassword(encoder.encode(newPassword), false, now);
		sessions.endSessionsAfterCommit(userId);
		log.info("User {} changed their password", userId);
	}

	public static AuthenticatedUser principal(UserAccount account) {
		return new AuthenticatedUser(account.getId(), account.getEmail(), account.getDisplayName(), account.getRole(),
				account.isSynthetic(), account.isMustChangePassword(), null);
	}

	private void wrongPassword(UserAccount account, Instant now) {
		if (account.recordFailedLogin(now, maxFailures, lockout)) {
			// no session ends here: a lockout only stops new logins (see the class comment)
			log.warn("User {} locked until {} after {} wrong passwords", account.getId(), account.getLockedUntil(),
					maxFailures);
		}
	}

	private static AuthenticatedUser fail(String reason, UserAccount account) {
		log.info("Login failed: {}{}", reason, account == null ? "" : " (user " + account.getId() + ")");
		throw new LoginFailedException();
	}
}
