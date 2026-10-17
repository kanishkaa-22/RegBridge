package com.regbridge.core.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.security.ApiKeyAuthenticator;
import com.regbridge.core.security.ApiKeys;
import com.regbridge.core.security.AuthenticatedUser;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.WithPostgres;
import com.regbridge.core.user.UserAdminItem;
import com.regbridge.core.user.UserAlreadyExistsException;
import com.regbridge.core.user.UserRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service accounts and API keys against the database, including the key actually authenticating. Every test is
 * ROLLED BACK; counts are live; direct SQL first flushes Hibernate's pending changes.
 */
@SpringBootTest
@WithPostgres
@Transactional
class ApiKeyAdminServiceTest {

	@Autowired
	private ApiKeyAdminService service;

	@Autowired
	private UserAdminService users;

	@Autowired
	private ApiKeyAuthenticator authenticator;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private UUID admin;

	@BeforeEach
	void setUp() {
		admin = jdbc.queryForObject("select id from app_user where email = 'seed-bot@regbridge.local'", UUID.class);
	}

	@Test
	void aNewServiceAccountHasNoPasswordAndItsNewKeyAuthenticatesIt() {
		UserAdminItem account = newServiceAccount();
		assertThat(account.role()).isEqualTo(UserRole.service);
		assertThat(account.mustChangePassword()).isFalse();
		entityManager.flush();
		assertThat(jdbc.queryForObject("select password_hash from app_user where id = ?", String.class, account.id()))
				.isNull();

		Instant before = Instant.now();
		ApiKeyItem.Created created = service.createKey(admin, account.id(),
				new ApiKeyRequests.CreateApiKey("  ai-service test  ", null));
		ApiKeyItem key = created.key();
		assertThat(key.label()).isEqualTo("ai-service test");
		assertThat(key.status()).isEqualTo("active");
		assertThat(key.serviceAccountName()).isEqualTo(account.displayName());
		assertThat(key.createdByName()).isEqualTo("Synthetic data seeder");
		assertThat(key.expiresAt()).isBetween(before.plus(Duration.ofDays(180)).minusSeconds(5),
				Instant.now().plus(Duration.ofDays(180)).plusSeconds(5));
		assertThat(created.apiKey()).startsWith("rbk_" + key.keyId() + "_");

		AuthenticatedUser service = authenticator.authenticate(created.apiKey()).orElseThrow();
		assertThat(service.id()).isEqualTo(account.id());
		assertThat(service.role()).isEqualTo(UserRole.service);
		assertThat(service.apiKeyId()).isEqualTo(key.keyId());

		// only the hash is stored, never the secret
		Map<String, Object> row = jdbc.queryForMap("select key_hash, is_synthetic from service_api_key where id = ?", key.id());
		assertThat(row.get("key_hash")).isEqualTo(ApiKeys.hash(ApiKeys.parse(created.apiKey()).secret()));
		assertThat(row.get("is_synthetic")).isEqualTo(true);
		assertThat(jdbc.queryForObject("select count(*) from audit_log where table_name = 'service_api_key' "
				+ "and row_pk->>'id' = ? and actor_id = ? and new_data->'key_hash' is null", Integer.class,
				key.id().toString(), admin)).isEqualTo(1);
	}

	@Test
	void twoWorkingKeysAllowRotationAThirdIsRefusedUntilOneIsRevoked() {
		UUID account = newServiceAccount().id();
		ApiKeyItem.Created first = service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("old", 30));
		ApiKeyItem.Created second = service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("new", 365));
		assertThatThrownBy(() -> service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("third", null)))
				.isInstanceOf(ApiKeyAdminService.ApiKeyNotAllowedException.class)
				.hasMessageContaining("already has 2 working keys");

		ApiKeyItem revoked = service.revoke(admin, first.key().id());
		assertThat(revoked.status()).isEqualTo("revoked");
		assertThat(revoked.revokedByName()).isEqualTo("Synthetic data seeder");
		assertThat(authenticator.authenticate(first.apiKey())).isEmpty();
		assertThat(authenticator.authenticate(second.apiKey())).isPresent();
		assertThatThrownBy(() -> service.revoke(admin, first.key().id()))
				.isInstanceOf(ApiKeyAdminService.ApiKeyAlreadyRevokedException.class);
		assertThat(service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("third", null)).key().status())
				.isEqualTo("active");
	}

	@Test
	void expiredKeysDontWorkAndDontCountAsWorking() {
		UUID account = newServiceAccount().id();
		entityManager.flush();
		jdbc.update("""
				insert into service_api_key (user_id, key_id, key_hash, label, created_by, created_at, expires_at, is_synthetic)
				values (?, 'expiredkey01', ?, 'expired', ?, now() - interval '2 days', now() - interval '1 day', true)""",
				account, ApiKeys.hash("A".repeat(43)), admin);
		assertThat(authenticator.authenticate("rbk_expiredkey01_" + "A".repeat(43))).isEmpty();
		service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("one", null));
		service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("two", null));
		assertThat(service.list(account, "expired", PageRequest.of(0, 10)).items())
				.singleElement().satisfies(key -> assertThat(key.keyId()).isEqualTo("expiredkey01"));
		assertThat(service.list(account, "active", PageRequest.of(0, 10)).totalItems()).isEqualTo(2);
	}

	@Test
	void keysOnlyForActiveServiceAccounts() {
		UUID reviewer = jdbc.queryForObject("select id from app_user where email = 'reviewer.a@regbridge.local'",
				UUID.class);
		assertThatThrownBy(() -> service.createKey(admin, reviewer, new ApiKeyRequests.CreateApiKey("x", null)))
				.isInstanceOf(ApiKeyAdminService.ApiKeyNotAllowedException.class)
				.hasMessageContaining("Only a service account");
		UUID account = newServiceAccount().id();
		ApiKeyItem.Created key = service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("x", null));
		users.deactivate(admin, account);
		assertThat(authenticator.authenticate(key.apiKey())).isEmpty();
		assertThatThrownBy(() -> service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("y", null)))
				.isInstanceOf(ApiKeyAdminService.ApiKeyNotAllowedException.class).hasMessageContaining("inactive");
	}

	@Test
	void badInputIs400AndUnknownIdsAre404() {
		UUID account = newServiceAccount().id();
		assertThatThrownBy(() -> service.createKey(admin, account, null)).isInstanceOf(InvalidInputException.class);
		assertThatThrownBy(() -> service.createKey(admin, account, new ApiKeyRequests.CreateApiKey(" ", null)))
				.isInstanceOf(InvalidInputException.class);
		assertThatThrownBy(() -> service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("x".repeat(101), null)))
				.isInstanceOf(InvalidInputException.class);
		assertThatThrownBy(() -> service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("x", 0)))
				.isInstanceOf(InvalidInputException.class);
		assertThatThrownBy(() -> service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("x", 366)))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("1 to 365");
		assertThatThrownBy(() -> service.revoke(admin, UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service.list(null, "maybe", PageRequest.of(0, 5)))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("active, expired, revoked");
		assertThatThrownBy(() -> service.createServiceAccount(admin,
				new ApiKeyRequests.CreateServiceAccount("AI-SERVICE@regbridge.local", "Twin")))
				.isInstanceOf(UserAlreadyExistsException.class);
	}

	@Test
	void listAndDetailUseAFixedNumberOfStatements() {
		UUID account = newServiceAccount().id();
		service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("one", null));
		UUID second = service.createKey(admin, account, new ApiKeyRequests.CreateApiKey("two", null)).key().id();
		entityManager.flush();
		entityManager.clear();
		StatementCounter counter = new StatementCounter(entityManagerFactory);
		long all = jdbc.queryForObject("select count(*) from service_api_key", Long.class);

		StatementCounter.Counted<PageResponse<ApiKeyItem>> page = counter.count(() -> service.list(null, null,
				PageRequest.of(0, 1)));
		assertThat(page.statements()).isEqualTo(2);
		assertThat(page.result().totalItems()).isEqualTo(all);
		assertThat(page.result().sort()).containsExactly("createdAt,desc", "id,asc");

		StatementCounter.Counted<PageResponse<ApiKeyItem>> mine = counter.count(() -> service.list(account, "active",
				PageRequest.of(0, 10, Sort.by("expiresAt"))));
		assertThat(mine.statements()).isEqualTo(1);
		assertThat(mine.result().items()).hasSize(2).allSatisfy(key -> assertThat(key.status()).isEqualTo("active"));

		assertThat(counter.count(() -> service.get(second)).statements()).isEqualTo(1);
	}

	private UserAdminItem newServiceAccount() {
		return service.createServiceAccount(admin, new ApiKeyRequests.CreateServiceAccount(
				"svc-" + UUID.randomUUID() + "@example.in", "Test service"));
	}
}
