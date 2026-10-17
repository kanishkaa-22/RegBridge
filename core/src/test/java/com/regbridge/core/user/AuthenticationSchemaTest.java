package com.regbridge.core.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * V9 on the seeded test container: BCrypt-only password hashes, no password for service accounts, API keys (format,
 * owner, only revocation changes), synthetic credentials refused on real data, always an active admin, and no secret
 * in the audit log. Refusals run as the schema owner (OwnerSql), so they test the constraint or trigger itself.
 * Every test is ROLLED BACK.
 */
@SpringBootTest
@WithPostgres
@Transactional
class AuthenticationSchemaTest {

	/** The seed's demo password hash and API key (docs/synthetic-data/generate_synthetic.py; synthetic data only). */
	static final String DEMO_HASH = "$2b$10$/kNeysyH3SmUSClSYSJjPul3KmmsFq44Z9zhDWuyFkitoTLZI87Yi";
	static final String DEMO_KEY_SECRET = "SYNTHETIC-demo-key-not-secret-0123456789abc";
	static final String HASH_TAIL = "/kNeysyH3SmUSClSYSJjPul3KmmsFq44Z9zhDWuyFkitoTLZI87Yi";   // 53 characters
	static final String HEX64 = "51d4685e019194710079c6d6ac65208ef306d68ef1aea992f9b2ee6c1279c6a7";

	@Autowired
	private JdbcTemplate jdbc;

	/** Safety nets run as the schema owner: they test the trigger or constraint, not a permission. */
	@Autowired
	private OwnerSql owner;

	private UUID admin;
	private UUID reviewerA;
	private UUID reviewerB;
	private UUID aiService;

	@BeforeEach
	void setUp() {
		admin = userId("seed-bot@regbridge.local");
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
		aiService = userId("ai-service@regbridge.local");
		jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, admin.toString());
	}

	// ---------------- the seed's demo credentials ----------------

	@Test
	void syntheticPeopleHaveTheDemoPasswordAndTheAiServiceHasTheDemoKey() throws Exception {
		// the seed's people (tests that commit create other synthetic users, with their own passwords)
		assertThat(jdbc.queryForList("""
				select password_hash from app_user
				where is_synthetic and role <> 'service' and email like '%@regbridge.local'""", String.class))
				.hasSize(5).containsOnly(DEMO_HASH);
		assertThat(jdbc.queryForObject("select password_hash from app_user where id = ?", String.class, aiService)).isNull();
		Map<String, Object> key = jdbc.queryForMap("select user_id, key_hash, revoked_at from service_api_key where key_id = 'demoaisvc001'");
		assertThat(key.get("user_id")).isEqualTo(aiService);
		assertThat(key.get("key_hash")).isEqualTo(HexFormat.of().formatHex(
				MessageDigest.getInstance("SHA-256").digest(DEMO_KEY_SECRET.getBytes(StandardCharsets.UTF_8))));
		assertThat(key.get("revoked_at")).isNull();
	}

	// ---------------- passwords (regex CHECK app_user_password_bcrypt) ----------------

	@ParameterizedTest
	@ValueSource(strings = {"$2b$10$" + HASH_TAIL, "$2a$12$" + HASH_TAIL, "$2y$31$" + HASH_TAIL, "$2b$19$" + HASH_TAIL})
	void bcryptHashesFromCost10Up(String hash) {
		assertThat(jdbc.update("update app_user set password_hash = ? where id = ?", hash, reviewerA)).isEqualTo(1);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"$2b$09$" + HASH_TAIL,                       // cost below 10
			"$2b$32$" + HASH_TAIL,                       // cost above 31
			"$2x$12$" + HASH_TAIL,                       // not a BCrypt variant
			"$2b$12$" + "/kNeysyH3SmUSClSYSJjPul3KmmsFq44Z9zhDWuyFkitoTLZI87Y",   // 52 characters
			"$2b$12$" + "/kNeysyH3SmUSClSYSJjPul3KmmsFq44Z9zhDWuyFkitoTLZI87Yi!",  // 54, with a foreign character
			"RegBridge-Demo-2026",                        // a plain password
			"{bcrypt}$2b$12$/kNeysyH3SmUSClSYSJjPul3KmmsFq44Z9zhDWuyFkitoTLZI87Yi"})   // prefixed
	void anythingElseIsRefused(String hash) {
		assertThatThrownBy(() -> owner.update("update app_user set password_hash = ? where id = ?", hash, reviewerA))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("app_user_password_bcrypt");
	}

	@Test
	void aServiceAccountNeverHasAPassword() {
		assertThatThrownBy(() -> owner.update("update app_user set password_hash = ? where id = ?", DEMO_HASH, aiService))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("app_user_service_no_password");
	}

	@Test
	void emailsAreUniqueIgnoringCase() {
		assertThatThrownBy(() -> owner.update("""
				insert into app_user (email, display_name, role, is_synthetic)
				values ('REVIEWER.A@regbridge.local', 'Duplicate', 'reviewer', true)"""))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("app_user_email_uq");
	}

	// ---------------- API keys (regex CHECKs, owner, revocation) ----------------

	@ParameterizedTest
	@ValueSource(strings = {"abc123xyz789", "000000000000", "zzzzzzzzzzzz"})
	void keyIdsAreTwelveLowerCaseLettersOrDigits(String keyId) {
		assertThat(insertKey(keyId, HEX64, aiService, true)).isEqualTo(1);
	}

	@ParameterizedTest
	@ValueSource(strings = {"ABC123xyz789", "abc123xyz78", "abc123xyz7890", "abc_23xyz789", "abc-23xyz789", ""})
	void otherKeyIdsAreRefused(String keyId) {
		assertThatThrownBy(() -> owner.call(() -> insertKey(keyId, HEX64, aiService, true)))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("service_api_key_id_format");
	}

	@ParameterizedTest
	@ValueSource(strings = {"51D4685E019194710079C6D6AC65208EF306D68EF1AEA992F9B2EE6C1279C6A7",   // upper case
			"51d4685e019194710079c6d6ac65208ef306d68ef1aea992f9b2ee6c1279c6a",                    // 63
			"51d4685e019194710079c6d6ac65208ef306d68ef1aea992f9b2ee6c1279c6a7f",                  // 65
			"g1d4685e019194710079c6d6ac65208ef306d68ef1aea992f9b2ee6c1279c6a7"})                  // not hex
	void keyHashesAreLowerCaseSha256Hex(String hash) {
		assertThatThrownBy(() -> owner.call(() -> insertKey("abc123xyz789", hash, aiService, true)))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("service_api_key_hash_format");
	}

	@Test
	void aKeyBelongsToAnActiveServiceAccountOfTheSameDataKind() {
		assertThatThrownBy(() -> owner.call(() -> insertKey("abc123xyz789", HEX64, reviewerA, true)))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("is not an active service account");
		assertThatThrownBy(() -> owner.call(() -> insertKey("abc123xyz789", HEX64, aiService, false)))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("cannot be mixed");
		jdbc.update("update app_user set is_active = false where id = ?", aiService);
		assertThatThrownBy(() -> owner.call(() -> insertKey("abc123xyz789", HEX64, aiService, true)))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("is not an active service account");
	}

	@Test
	void onlyAnAdminCreatesKeysAndNoKeyStartsRevoked() {
		assertThatThrownBy(() -> owner.update("""
				insert into service_api_key (user_id, key_id, key_hash, label, created_by, is_synthetic)
				values (?, 'abc123xyz789', ?, 'x', ?, true)""", aiService, HEX64, reviewerA))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("only an admin creates");
		assertThatThrownBy(() -> owner.update("""
				insert into service_api_key (user_id, key_id, key_hash, label, revoked_at, revoked_by, is_synthetic)
				values (?, 'abc123xyz789', ?, 'x', now(), ?, true)""", aiService, HEX64, admin))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("cannot be revoked already");
	}

	@Test
	void onlyTheRevocationChangesOnceByAnAdmin() {
		assertThatThrownBy(() -> owner.update("update service_api_key set label = 'renamed' where key_id = 'demoaisvc001'"))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("only the revocation can change");
		assertThatThrownBy(() -> owner.update(
				"update service_api_key set revoked_at = now(), revoked_by = ? where key_id = 'demoaisvc001'", reviewerB))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("only an admin revokes");
		assertThat(jdbc.update("update service_api_key set revoked_at = now(), revoked_by = ? where key_id = 'demoaisvc001'",
				admin)).isEqualTo(1);
		assertThatThrownBy(() -> owner.update(
				"update service_api_key set revoked_at = now(), revoked_by = ? where key_id = 'demoaisvc001'", admin))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("already revoked");
	}

	// ---------------- synthetic credentials never on real data ----------------

	@Test
	void aRealDatabaseRefusesSyntheticCredentialsButNotRealOnes() {
		jdbc.queryForObject("select set_config('regbridge.data_kind', 'real', true)", String.class);
		assertThatThrownBy(() -> owner.update("update app_user set password_hash = ? where id = ?", DEMO_HASH, reviewerA))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("synthetic credentials are not allowed");
		assertThatThrownBy(() -> owner.call(() -> insertKey("abc123xyz789", HEX64, aiService, true)))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("synthetic credentials are not allowed");
		assertThat(jdbc.update("""
				insert into app_user (email, display_name, role, password_hash, is_synthetic)
				values ('real.admin@example.invalid', 'Real Admin', 'admin', ?, false)""", DEMO_HASH)).isEqualTo(1);
	}

	// ---------------- always an active admin ----------------

	@Test
	void theLastActiveAdminCannotBeDemotedOrDeactivated() {
		assertThatThrownBy(() -> owner.update("update app_user set is_active = false where id = ?", admin))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("last active admin");
		assertThatThrownBy(() -> owner.update("update app_user set role = 'reviewer' where id = ?", admin))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("last active admin");
		// with a second synthetic admin, the first may go
		jdbc.update("update app_user set role = 'admin' where id = ?", reviewerB);
		assertThat(jdbc.update("update app_user set role = 'reviewer' where id = ?", admin)).isEqualTo(1);
		// counted per data kind: the only real admin is the last one of real data
		jdbc.update("""
				insert into app_user (email, display_name, role, is_synthetic)
				values ('real.admin@example.invalid', 'Real Admin', 'admin', false)""");
		assertThatThrownBy(() -> owner.update("update app_user set is_active = false where email = 'real.admin@example.invalid'"))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("last active admin");
	}

	// ---------------- no secrets in the audit log ----------------

	@Test
	void theAuditLogNeverHoldsPasswordOrKeyHashes() {
		jdbc.update("update app_user set password_hash = ?, failed_login_count = 2 where id = ?", "$2a$12$" + HASH_TAIL, reviewerA);
		insertKey("abc123xyz789", HEX64, aiService, true);

		Map<String, Object> userAudit = jdbc.queryForMap("""
				select old_data::text as old_data, new_data::text as new_data from audit_log
				where table_name = 'app_user' and row_pk ->> 'id' = ? order by id desc limit 1""", reviewerA.toString());
		Map<String, Object> keyAudit = jdbc.queryForMap("""
				select new_data::text as new_data from audit_log
				where table_name = 'service_api_key' and new_data ->> 'key_id' = 'abc123xyz789'""");
		assertThat((String) userAudit.get("new_data")).contains("\"failed_login_count\": 2").doesNotContain("password_hash")
				.doesNotContain("$2");
		assertThat((String) userAudit.get("old_data")).doesNotContain("password_hash");
		assertThat((String) keyAudit.get("new_data")).contains("abc123xyz789").doesNotContain("key_hash").doesNotContain(HEX64);
	}

	// ---------------- helpers ----------------

	private int insertKey(String keyId, String hash, UUID user, boolean synthetic) {
		return jdbc.update("insert into service_api_key (user_id, key_id, key_hash, label, is_synthetic) values (?, ?, ?, 'test key', ?)",
				user, keyId, hash, synthetic);
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
