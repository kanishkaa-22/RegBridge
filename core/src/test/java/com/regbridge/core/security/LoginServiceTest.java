package com.regbridge.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.testsupport.HttpLogins;
import com.regbridge.core.testsupport.WithPostgres;
import com.regbridge.core.user.UserRole;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Login rules against the database, on seed Reviewer A. Every test is ROLLED BACK (the failures the service
 * commits in real use stay inside the test's transaction). Direct SQL reads first flush Hibernate's pending changes,
 * as a commit does in real use.
 */
@SpringBootTest
@WithPostgres
@Transactional
class LoginServiceTest {

	private static final String EMAIL = "reviewer.a@regbridge.local";

	@Autowired
	private LoginService service;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManager entityManager;

	private UUID reviewerA;

	@BeforeEach
	void setUp() {
		reviewerA = jdbc.queryForObject("select id from app_user where email = ?", UUID.class, EMAIL);
	}

	@Test
	void theDemoPasswordLogsInAndTheEmailIgnoresCaseAndSpaces() {
		AuthenticatedUser user = service.login("  Reviewer.A@RegBridge.local ", HttpLogins.DEMO_PASSWORD);
		assertThat(user.id()).isEqualTo(reviewerA);
		assertThat(user.role()).isEqualTo(UserRole.reviewer);
		assertThat(user.synthetic()).isTrue();
		assertThat(user.apiKeyId()).isNull();
	}

	@Test
	void wrongPasswordsCountAndASuccessResetsTheCount() {
		for (int i = 0; i < 4; i++) {
			assertThatThrownBy(() -> service.login(EMAIL, "wrong")).isInstanceOf(LoginFailedException.class);
		}
		assertThat(failedCount()).isEqualTo(4);
		service.login(EMAIL, HttpLogins.DEMO_PASSWORD);
		assertThat(failedCount()).isZero();
	}

	@Test
	void theFifthWrongPasswordLocksForFifteenMinutes() {
		Instant before = Instant.now();
		for (int i = 0; i < 5; i++) {
			assertThatThrownBy(() -> service.login(EMAIL, "wrong")).isInstanceOf(LoginFailedException.class);
		}
		entityManager.flush();
		Instant lockedUntil = jdbc.queryForObject("select locked_until from app_user where id = ?", Instant.class,
				reviewerA);
		assertThat(lockedUntil).isBetween(before.plusSeconds(15 * 60 - 5), Instant.now().plusSeconds(15 * 60 + 5));
		assertThat(failedCount()).isZero();
		// locked: even the right password fails, and attempts while locked don't count
		assertThatThrownBy(() -> service.login(EMAIL, HttpLogins.DEMO_PASSWORD)).isInstanceOf(LoginFailedException.class);
		assertThatThrownBy(() -> service.login(EMAIL, "wrong")).isInstanceOf(LoginFailedException.class);
		assertThat(failedCount()).isZero();
	}

	@Test
	void anExpiredLockNoLongerBlocksAndIsClearedAtLogin() {
		jdbc.update("update app_user set locked_until = now() - interval '1 minute' where id = ?", reviewerA);
		service.login(EMAIL, HttpLogins.DEMO_PASSWORD);
		entityManager.flush();
		assertThat(jdbc.queryForObject("select locked_until from app_user where id = ?", Instant.class, reviewerA)).isNull();
	}

	@Test
	void inactiveUsersAndServiceAccountsCannotLogIn() {
		assertThatThrownBy(() -> service.login("reviewer.c@regbridge.local", HttpLogins.DEMO_PASSWORD))
				.isInstanceOf(LoginFailedException.class);
		assertThatThrownBy(() -> service.login("ai-service@regbridge.local", HttpLogins.DEMO_PASSWORD))
				.isInstanceOf(LoginFailedException.class);
		assertThatThrownBy(() -> service.login(null, null)).isInstanceOf(LoginFailedException.class);
	}

	@Test
	void aSyntheticAccountNeverLogsInWhereTheDatabaseHoldsRealData() {
		jdbc.queryForObject("select set_config('regbridge.data_kind', 'real', true)", String.class);
		assertThatThrownBy(() -> service.login(EMAIL, HttpLogins.DEMO_PASSWORD)).isInstanceOf(LoginFailedException.class);
		assertThat(failedCount()).isZero();   // not a wrong password: nothing counted
	}

	@Test
	void changingTheOwnPasswordChecksTheCurrentOneAndThePolicy() {
		assertThatThrownBy(() -> service.changeOwnPassword(reviewerA, "wrong", "a new long password"))
				.isInstanceOf(CurrentPasswordIncorrectException.class);
		assertThat(failedCount()).isEqualTo(1);
		assertThatThrownBy(() -> service.changeOwnPassword(reviewerA, HttpLogins.DEMO_PASSWORD, "short"))
				.isInstanceOf(PasswordNotAcceptedException.class);
		assertThatThrownBy(() -> service.changeOwnPassword(reviewerA, HttpLogins.DEMO_PASSWORD, HttpLogins.DEMO_PASSWORD))
				.isInstanceOf(PasswordNotAcceptedException.class).hasMessageContaining("demo password");

		service.changeOwnPassword(reviewerA, HttpLogins.DEMO_PASSWORD, "a new long password");
		assertThat(service.login(EMAIL, "a new long password").mustChangePassword()).isFalse();
		assertThatThrownBy(() -> service.login(EMAIL, HttpLogins.DEMO_PASSWORD)).isInstanceOf(LoginFailedException.class);
		entityManager.flush();
		assertThat(jdbc.queryForObject("select password_hash from app_user where id = ?", String.class, reviewerA))
				.startsWith("$2a$10$");   // test cost; the app uses 12
	}

	private int failedCount() {
		entityManager.flush();
		return jdbc.queryForObject("select failed_login_count from app_user where id = ?", Integer.class, reviewerA);
	}
}
