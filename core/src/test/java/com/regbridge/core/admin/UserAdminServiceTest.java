package com.regbridge.core.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.WithPostgres;
import com.regbridge.core.user.CreateUserRequest;
import com.regbridge.core.user.LastActiveAdminException;
import com.regbridge.core.user.NotAllowedOnSelfException;
import com.regbridge.core.user.UserAdminItem;
import com.regbridge.core.user.UserAlreadyExistsException;
import com.regbridge.core.user.UserNotFoundException;
import com.regbridge.core.user.UserRole;
import com.regbridge.core.user.UserStateConflictException;
import com.regbridge.core.user.UserWithTemporaryPassword;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

/**
 * User management rules and statement counts. Every test is ROLLED BACK; counts are live. Direct SQL first flushes
 * Hibernate's pending changes (a commit does that in real use) and, after changing a row, clears the persistence
 * context so the service reads the row again.
 */
@SpringBootTest
@WithPostgres
@Transactional
class UserAdminServiceTest {

	@Autowired
	private UserAdminService service;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private OwnerSql owner;

	@Autowired
	private PasswordEncoder encoder;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private UUID admin;

	@BeforeEach
	void setUp() {
		admin = jdbc.queryForObject("select id from app_user where email = 'seed-bot@regbridge.local'", UUID.class);
	}

	@Test
	void createGivesATemporaryPasswordThatMustBeChangedAndTakesTheDatabasesDataKind() {
		UserWithTemporaryPassword created = service.create(admin,
				new CreateUserRequest(" New.Reviewer@Example.IN ", " New Reviewer ", UserRole.reviewer));

		UserAdminItem user = created.user();
		assertThat(user.email()).isEqualTo("new.reviewer@example.in");
		assertThat(user.displayName()).isEqualTo("New Reviewer");
		assertThat(user.mustChangePassword()).isTrue();
		assertThat(user.active()).isTrue();
		assertThat(user.synthetic()).isTrue();   // the test database's data kind is not set = synthetic
		String hash = jdbc.queryForObject("select password_hash from app_user where id = ?", String.class, user.id());
		assertThat(encoder.matches(created.temporaryPassword(), hash)).isTrue();
		assertThat(service.get(user.id())).isEqualTo(user);
	}

	@Test
	void createRefusesDuplicatesServiceRoleAndMissingFields() {
		assertThatThrownBy(() -> service.create(admin,
				new CreateUserRequest("REVIEWER.A@regbridge.local", "Twin", UserRole.reviewer)))
				.isInstanceOf(UserAlreadyExistsException.class);
		assertThatThrownBy(() -> service.create(admin, new CreateUserRequest("svc@example.in", "Svc", UserRole.service)))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("service-accounts");
		assertThatThrownBy(() -> service.create(admin, new CreateUserRequest("x@example.in", "X", null)))
				.isInstanceOf(InvalidInputException.class);
		assertThatThrownBy(() -> service.create(admin, null)).isInstanceOf(InvalidInputException.class);
	}

	@Test
	void theLastActiveAdminCannotBeDemotedOrDeactivated() {
		// make the seed admin the only active synthetic admin (rolled back with the test)
		owner.update("update app_user set is_active = false where role = 'admin' and is_synthetic and id <> ?", admin);
		UUID otherAdmin = service.create(admin, new CreateUserRequest("admin2@example.in", "Admin 2", UserRole.admin))
				.user().id();
		// two active admins: the new one can be demoted...
		assertThat(service.changeRole(admin, otherAdmin, UserRole.viewer).role()).isEqualTo(UserRole.viewer);
		// ...now the seed admin is the last one
		assertThatThrownBy(() -> service.changeRole(admin, admin, UserRole.reviewer))
				.isInstanceOf(LastActiveAdminException.class);
		assertThat(service.changeRole(admin, otherAdmin, UserRole.admin).role()).isEqualTo(UserRole.admin);
		assertThat(service.deactivate(admin, otherAdmin).active()).isFalse();
		assertThatThrownBy(() -> service.changeRole(admin, admin, UserRole.viewer))
				.isInstanceOf(LastActiveAdminException.class);
	}

	@Test
	void anAdminCannotDeactivateThemselvesOrResetTheirOwnPassword() {
		assertThatThrownBy(() -> service.deactivate(admin, admin)).isInstanceOf(NotAllowedOnSelfException.class);
		assertThatThrownBy(() -> service.resetPassword(admin, admin)).isInstanceOf(NotAllowedOnSelfException.class);
	}

	@Test
	void stateChangesAreCheckedAndRolesStayForPeople() {
		UUID user = service.create(admin, new CreateUserRequest("states@example.in", "States", UserRole.viewer))
				.user().id();
		assertThatThrownBy(() -> service.reactivate(admin, user)).isInstanceOf(UserStateConflictException.class)
				.hasMessageContaining("already active");
		service.deactivate(admin, user);
		assertThatThrownBy(() -> service.deactivate(admin, user)).isInstanceOf(UserStateConflictException.class)
				.hasMessageContaining("already inactive");
		assertThat(service.reactivate(admin, user).active()).isTrue();
		assertThat(service.changeRole(admin, user, UserRole.viewer).role()).isEqualTo(UserRole.viewer);   // no change
		assertThatThrownBy(() -> service.changeRole(admin, user, UserRole.service))
				.isInstanceOf(InvalidInputException.class);

		UUID aiService = jdbc.queryForObject("select id from app_user where role = 'service' and is_synthetic limit 1",
				UUID.class);
		assertThatThrownBy(() -> service.changeRole(admin, aiService, UserRole.reviewer))
				.isInstanceOf(UserStateConflictException.class).hasMessageContaining("stays a service account");
		assertThatThrownBy(() -> service.resetPassword(admin, aiService))
				.isInstanceOf(UserStateConflictException.class);
		assertThatThrownBy(() -> service.unlock(admin, UUID.randomUUID())).isInstanceOf(UserNotFoundException.class);
	}

	@Test
	void resetAndUnlockClearTheLockout() {
		UUID user = service.create(admin, new CreateUserRequest("locked@example.in", "Locked", UserRole.viewer))
				.user().id();
		entityManager.flush();
		jdbc.update("update app_user set failed_login_count = 3, locked_until = now() + interval '10 minutes' where id = ?",
				user);
		entityManager.clear();
		assertThat(service.get(user).locked()).isTrue();
		UserAdminItem unlocked = service.unlock(admin, user);
		assertThat(unlocked.locked()).isFalse();
		assertThat(unlocked.failedLoginCount()).isZero();

		entityManager.flush();
		jdbc.update("update app_user set locked_until = now() + interval '10 minutes' where id = ?", user);
		entityManager.clear();
		UserWithTemporaryPassword reset = service.resetPassword(admin, user);
		assertThat(reset.user().locked()).isFalse();
		assertThat(reset.user().mustChangePassword()).isTrue();
		assertThat(reset.temporaryPassword()).hasSize(20);
	}

	@Test
	void everyChangeIsAuditedWithTheAdminAsActor() {
		UUID user = service.create(admin, new CreateUserRequest("audited@example.in", "Audited", UserRole.viewer))
				.user().id();
		service.changeRole(admin, user, UserRole.reviewer);
		service.deactivate(admin, user);
		entityManager.flush();
		assertThat(jdbc.queryForList("""
				select actor_id from audit_log where table_name = 'app_user' and row_pk->>'id' = ? order by id""",
				UUID.class, user.toString())).hasSize(3).containsOnly(admin);
	}

	@Test
	void listAndDetailUseAFixedNumberOfStatements() {
		StatementCounter counter = new StatementCounter(entityManagerFactory);
		long users = jdbc.queryForObject("select count(*) from app_user", Long.class);
		StatementCounter.Counted<PageResponse<UserAdminItem>> page = counter.count(() -> service.list(null, null,
				PageRequest.of(0, 2, Sort.by("email"))));
		assertThat(page.statements()).isEqualTo(2);
		assertThat(page.result().totalItems()).isEqualTo(users);
		assertThat(page.result().sort()).containsExactly("email,asc", "id,asc");

		long activeReviewers = jdbc.queryForObject("select count(*) from app_user where role = 'reviewer' and is_active",
				Long.class);
		StatementCounter.Counted<PageResponse<UserAdminItem>> reviewers = counter.count(() -> service.list(
				UserRole.reviewer, true, PageRequest.of(0, 100)));
		assertThat(reviewers.statements()).isEqualTo(1);
		assertThat(reviewers.result().items()).hasSize((int) activeReviewers)
				.allSatisfy(item -> assertThat(item.role()).isEqualTo(UserRole.reviewer));

		assertThat(counter.count(() -> service.get(admin)).statements()).isEqualTo(1);
		assertThatThrownBy(() -> service.list(null, null, PageRequest.of(0, 5, Sort.by("password"))))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("email, displayName, role, createdAt");
	}
}
