package com.regbridge.core.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.testsupport.HttpLogins;
import com.regbridge.core.testsupport.HttpLogins.Session;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Logging in for real: HTTP against the running app and the test database. Cookies and CSRF as a browser sees
 * them, failures that all look alike, lockout, temporary passwords, sessions ended by an admin's change, the API
 * key, and the audit actor. It COMMITS, so every account it changes is one it created itself (unique emails); the
 * seed accounts only log in successfully (which changes nothing).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@WithPostgres
class AuthenticationFlowTest {

	private static final String PROBLEM = "urn:regbridge:problem:";
	private static final String SEED_ADMIN = "seed-bot@regbridge.local";

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private ObjectMapper json;

	private HttpLogins logins;
	private Session admin;

	@BeforeEach
	void logInTheSeedAdmin() {
		logins = new HttpLogins(http, port, jdbc);
		admin = logins.login(SEED_ADMIN, HttpLogins.DEMO_PASSWORD);
	}

	@Test
	void cookiesAreSecureLaxTheSessionCookieIsHttpOnlyAndTheCsrfTokenRotatesAtLogin() {
		HttpResponse<String> csrf = send("GET", "/api/auth/csrf", null);
		String xsrfHeader = setCookie(csrf, "XSRF-TOKEN");
		assertThat(xsrfHeader).contains("Secure").contains("SameSite=Lax").contains("Path=/").doesNotContain("HttpOnly");
		String token = HttpLogins.cookie(csrf, "XSRF-TOKEN");
		assertThat(body(csrf).get("token").asString()).isEqualTo(token);

		HttpResponse<String> login = send("POST", "/api/auth/login", credentials("reviewer.a@regbridge.local",
				HttpLogins.DEMO_PASSWORD), "Cookie", "XSRF-TOKEN=" + token, "X-XSRF-TOKEN", token);
		assertThat(login.statusCode()).isEqualTo(200);
		assertThat(setCookie(login, "REGBRIDGE_SESSION")).contains("HttpOnly").contains("Secure").contains("SameSite=Lax")
				// a session cookie: no lifetime, so the browser drops it when it closes (the server ends it after 30 idle
				// minutes anyway); one cookie for all tabs of the browser
				.doesNotContainIgnoringCase("Max-Age").doesNotContainIgnoringCase("Expires");
		assertThat(setCookie(login, "XSRF-TOKEN")).doesNotContainIgnoringCase("Max-Age")
				.doesNotContainIgnoringCase("Expires");
		String session = HttpLogins.cookie(login, "REGBRIDGE_SESSION");
		String rotated = HttpLogins.cookie(login, "XSRF-TOKEN");
		assertThat(rotated).isNotEqualTo(token);

		// the browser now holds the new cookie: a header with the old token (e.g. read by a page before the login)
		// no longer matches it (double submit: the header must equal the cookie the request carries)
		HttpResponse<String> withOld = send("POST", "/api/auth/logout", null,
				"Cookie", "REGBRIDGE_SESSION=" + session + "; XSRF-TOKEN=" + rotated, "X-XSRF-TOKEN", token);
		assertProblem(withOld, 403, "csrf-invalid");
		Session reviewer = new Session(session, rotated);
		assertThat(send("GET", "/api/auth/me", null, reviewer.headers()).statusCode()).isEqualTo(200);
		assertThat(send("POST", "/api/auth/logout", null, reviewer.headers()).statusCode()).isEqualTo(204);
		assertProblem(send("GET", "/api/auth/me", null, reviewer.headers()), 401, "unauthenticated");
	}

	@Test
	void aSecondLoginOnTheSameSessionGetsANewSessionId() {
		Session first = logins.login("reviewer.b@regbridge.local", HttpLogins.DEMO_PASSWORD);
		HttpResponse<String> again = send("POST", "/api/auth/login",
				credentials("reviewer.b@regbridge.local", HttpLogins.DEMO_PASSWORD), first.headers());
		assertThat(again.statusCode()).isEqualTo(200);
		Session second = new Session(HttpLogins.cookie(again, "REGBRIDGE_SESSION"), HttpLogins.cookie(again, "XSRF-TOKEN"));
		assertThat(second.sessionId()).isNotEqualTo(first.sessionId());
		assertProblem(send("GET", "/api/auth/me", null, first.headers()), 401, "unauthenticated");
		assertThat(send("GET", "/api/auth/me", null, second.headers()).statusCode()).isEqualTo(200);
	}

	@Test
	void everyFailedLoginLooksTheSame() {
		Created user = createUser("reviewer");
		String password = changeTemporaryPassword(user);
		deactivate(user.id());
		List<String> bodies = List.of(
				failedLogin("nobody-" + UUID.randomUUID() + "@example.in", password),
				failedLogin(createUser("viewer").email(), "wrong password 123"),
				failedLogin(user.email(), password),                         // inactive, right password
				failedLogin("ai-service@regbridge.local", password),         // service account: no password
				failedLogin("", ""));
		assertThat(bodies).allSatisfy(body -> assertThat(body).isEqualTo(bodies.getFirst()));
		assertThat(bodies.getFirst()).contains(PROBLEM + "login-failed");
	}

	@Test
	void fiveWrongPasswordsBlockNewLoginsButKeepOpenSessionsAndAnAdminCanUnlock() {
		Created user = createUser("reviewer");
		String password = changeTemporaryPassword(user);
		Session working = logins.login(user.email(), password);   // the real user, already at work
		for (int i = 0; i < 4; i++) {
			failedLogin(user.email(), "not the password " + i);
		}
		assertThat(adminGet("/api/admin/users/" + user.id()).get("failedLoginCount").asInt()).isEqualTo(4);
		failedLogin(user.email(), "not the password 5");
		JsonNode locked = adminGet("/api/admin/users/" + user.id());
		assertThat(locked.get("locked").asBoolean()).isTrue();
		assertThat(locked.get("failedLoginCount").asInt()).isZero();
		failedLogin(user.email(), password);   // even the right password, while locked
		// someone else's wrong passwords must not log the real user out: the open session still works, writes too
		JsonNode me = body(send("GET", "/api/auth/me", null, working.headers()));
		assertThat(me.get("id").asString()).isEqualTo(user.id().toString());
		assertThat(send("GET", "/api/mappings", null, working.headers()).statusCode()).isEqualTo(200);
		assertProblem(send("POST", "/api/mappings", "{}", working.headers()), 400, "invalid-input");

		assertThat(send("POST", "/api/admin/users/" + user.id() + "/unlock", null, admin.headers()).statusCode())
				.isEqualTo(200);
		assertThat(logins.login(user.email(), password)).isNotNull();
	}

	@Test
	void aTemporaryPasswordMustBeChangedFirstAndTheChangeEndsTheSession() {
		Created user = createUser("reviewer");
		Session temporary = logins.login(user.email(), user.temporaryPassword());
		assertThat(body(send("GET", "/api/auth/me", null, temporary.headers())).get("mustChangePassword").asBoolean())
				.isTrue();
		assertProblem(send("GET", "/api/mappings", null, temporary.headers()), 403, "password-change-required");
		assertProblem(send("POST", "/api/auth/password",
				"{\"currentPassword\":\"wrong one\",\"newPassword\":\"a brand new password\"}", temporary.headers()),
				403, "current-password-incorrect");
		assertProblem(send("POST", "/api/auth/password",
				"{\"currentPassword\":\"" + user.temporaryPassword() + "\",\"newPassword\":\"short\"}",
				temporary.headers()), 400, "password-not-accepted");

		HttpResponse<String> changed = send("POST", "/api/auth/password",
				"{\"currentPassword\":\"" + user.temporaryPassword() + "\",\"newPassword\":\"a brand new password\"}",
				temporary.headers());
		assertThat(changed.statusCode()).isEqualTo(204);
		assertProblem(send("GET", "/api/auth/me", null, temporary.headers()), 401, "unauthenticated");

		Session own = logins.login(user.email(), "a brand new password");
		assertThat(body(send("GET", "/api/auth/me", null, own.headers())).get("mustChangePassword").asBoolean()).isFalse();
		assertThat(send("GET", "/api/mappings", null, own.headers()).statusCode()).isEqualTo(200);
		failedLogin(user.email(), user.temporaryPassword());
	}

	@Test
	void aRoleChangeAPasswordResetAndADeactivationEndTheUsersSessions() {
		Created user = createUser("reviewer");
		String password = changeTemporaryPassword(user);

		Session session = logins.login(user.email(), password);
		assertThat(send("POST", "/api/admin/users/" + user.id() + "/role", "{\"role\":\"viewer\"}", admin.headers())
				.statusCode()).isEqualTo(200);
		HttpResponse<String> ended = send("GET", "/api/auth/me", null, session.headers());
		assertProblem(ended, 401, "unauthenticated");
		assertThat(ended.body()).contains("session was ended");
		session = logins.login(user.email(), password);
		assertThat(body(send("GET", "/api/auth/me", null, session.headers())).get("role").asString()).isEqualTo("viewer");

		HttpResponse<String> reset = send("POST", "/api/admin/users/" + user.id() + "/reset-password", null,
				admin.headers());
		assertThat(reset.statusCode()).isEqualTo(200);
		String newTemporary = body(reset).get("temporaryPassword").asString();
		assertProblem(send("GET", "/api/auth/me", null, session.headers()), 401, "unauthenticated");
		failedLogin(user.email(), password);
		session = logins.login(user.email(), newTemporary);

		deactivate(user.id());
		assertProblem(send("GET", "/api/auth/me", null, session.headers()), 401, "unauthenticated");
		failedLogin(user.email(), newTemporary);
		assertThat(send("POST", "/api/admin/users/" + user.id() + "/reactivate", null, admin.headers()).statusCode())
				.isEqualTo(200);
		assertThat(logins.login(user.email(), newTemporary)).isNotNull();
	}

	@Test
	void adminRulesAndTheAuditActor() {
		UUID adminId = jdbc.queryForObject("select id from app_user where email = ?", UUID.class, SEED_ADMIN);
		assertProblem(send("POST", "/api/admin/users/" + adminId + "/deactivate", null, admin.headers()),
				403, "not-allowed-on-self");
		assertProblem(send("POST", "/api/admin/users/" + adminId + "/reset-password", null, admin.headers()),
				403, "not-allowed-on-self");

		Created user = createUser("viewer");
		assertProblem(send("POST", "/api/admin/users", "{\"email\":\"" + user.email().toUpperCase()
				+ "\",\"displayName\":\"Twin\",\"role\":\"viewer\"}", admin.headers()), 409, "user-already-exists");
		assertProblem(send("POST", "/api/admin/users", "{\"email\":\"svc-" + UUID.randomUUID()
				+ "@example.in\",\"displayName\":\"Svc\",\"role\":\"service\"}", admin.headers()), 400, "invalid-input");
		UUID aiService = jdbc.queryForObject("select id from app_user where email = 'ai-service@regbridge.local'",
				UUID.class);
		assertProblem(send("POST", "/api/admin/users/" + aiService + "/reset-password", null, admin.headers()),
				409, "service-account-has-no-password");

		Map<String, Object> audit = jdbc.queryForMap("""
				select actor_id, new_data from audit_log
				where table_name = 'app_user' and action = 'INSERT' and row_pk->>'id' = ?""", user.id().toString());
		assertThat(audit.get("actor_id")).isEqualTo(adminId);
		assertThat(audit.get("new_data").toString()).contains(user.email()).doesNotContain("password_hash")
				.doesNotContain("$2a$");

		Session reviewer = logins.login("reviewer.a@regbridge.local", HttpLogins.DEMO_PASSWORD);
		assertProblem(send("GET", "/api/admin/users", null, reviewer.headers()), 403, "access-denied");
	}

	@Test
	void theServiceAccountUsesItsApiKeyWithoutCsrfAndABadKeyIs401() {
		JsonNode me = body(send("GET", "/api/auth/me", null, "X-API-Key", HttpLogins.DEMO_API_KEY));
		assertThat(me.get("role").asString()).isEqualTo("service");
		assertThat(me.get("authenticatedBy").asString()).isEqualTo("api-key");
		String wrongSecret = HttpLogins.DEMO_API_KEY.substring(0, HttpLogins.DEMO_API_KEY.length() - 1) + "x";
		assertProblem(send("GET", "/api/auth/me", null, "X-API-Key", wrongSecret), 401, "unauthenticated");
		// no CSRF token and no cookie: the request reaches the service, which refuses the empty body
		assertProblem(send("POST", "/api/suggestion-runs", "{}", "X-API-Key", HttpLogins.DEMO_API_KEY),
				400, "invalid-input");
		// a service account can't log in with a password, and the old X-User-Id header means nothing
		assertProblem(send("GET", "/api/mappings", null, "X-User-Id", me.get("id").asString()), 401, "unauthenticated");
	}

	@Test
	void anAdminCreatesAServiceAccountAndAKeyThatWorksUntilRevoked() {
		HttpResponse<String> account = send("POST", "/api/admin/service-accounts", "{\"email\":\"svc-" + UUID.randomUUID()
				+ "@example.in\",\"displayName\":\"Flow service\"}", admin.headers());
		assertThat(account.statusCode()).as(account.body()).isEqualTo(201);
		String accountId = body(account).get("id").asString();
		assertThat(body(account).get("role").asString()).isEqualTo("service");

		HttpResponse<String> created = send("POST", "/api/admin/service-accounts/" + accountId + "/api-keys",
				"{\"label\":\"flow test\",\"validDays\":30}", admin.headers());
		assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
		String apiKey = body(created).get("apiKey").asString();
		String keyId = body(created).get("key").get("id").asString();
		assertThat(created.headers().firstValue("Location")).hasValueSatisfying(
				location -> assertThat(location).endsWith("/api/admin/api-keys/" + keyId));
		// the key is shown once: the list and the detail never contain it
		String list = send("GET", "/api/admin/api-keys?serviceAccountId=" + accountId, null, admin.headers()).body();
		assertThat(list).contains(keyId).doesNotContain(apiKey.substring(apiKey.lastIndexOf('_') + 1));

		JsonNode me = body(send("GET", "/api/auth/me", null, "X-API-Key", apiKey));
		assertThat(me.get("id").asString()).isEqualTo(accountId);
		assertThat(send("POST", "/api/admin/api-keys/" + keyId + "/revoke", null, admin.headers()).statusCode())
				.isEqualTo(200);
		assertProblem(send("GET", "/api/auth/me", null, "X-API-Key", apiKey), 401, "unauthenticated");
		assertProblem(send("POST", "/api/admin/api-keys/" + keyId + "/revoke", null, admin.headers()),
				409, "api-key-already-revoked");
	}

	@Test
	void responsesThatCarryATemporaryPasswordOrANewApiKeyAreNeverStored() {
		HttpResponse<String> created = send("POST", "/api/admin/users", "{\"email\":\"nostore-" + UUID.randomUUID()
				+ "@example.in\",\"displayName\":\"No store\",\"role\":\"viewer\"}", admin.headers());
		assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
		assertNeverStored(created);
		String userId = body(created).get("user").get("id").asString();
		HttpResponse<String> reset = send("POST", "/api/admin/users/" + userId + "/reset-password", null, admin.headers());
		assertThat(reset.statusCode()).as(reset.body()).isEqualTo(200);
		assertNeverStored(reset);

		HttpResponse<String> account = send("POST", "/api/admin/service-accounts", "{\"email\":\"svc-" + UUID.randomUUID()
				+ "@example.in\",\"displayName\":\"No store service\"}", admin.headers());
		HttpResponse<String> key = send("POST", "/api/admin/service-accounts/" + body(account).get("id").asString()
				+ "/api-keys", "{\"label\":\"no store\"}", admin.headers());
		assertThat(key.statusCode()).as(key.body()).isEqualTo(201);
		assertThat(body(key).get("apiKey").asString()).isNotBlank();
		assertNeverStored(key);
	}

	@Test
	void anAdminSeesWhoChangedWhatOnAUserAccount() {
		Created user = createUser("reviewer");
		String password = changeTemporaryPassword(user);
		for (int i = 1; i <= 5; i++) {
			failedLogin(user.email(), "not the password " + i);
		}
		post("/api/admin/users/" + user.id() + "/unlock", null);
		logins.login(user.email(), password);   // nothing to reset: no audit event
		failedLogin(user.email(), "one more wrong one");
		logins.login(user.email(), password);   // resets the count of wrong passwords
		post("/api/admin/users/" + user.id() + "/role", "{\"role\":\"viewer\"}");
		post("/api/admin/users/" + user.id() + "/reset-password", null);
		deactivate(user.id());
		post("/api/admin/users/" + user.id() + "/reactivate", null);

		HttpResponse<String> response = send("GET", "/api/admin/users/" + user.id() + "/history", null, admin.headers());
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		JsonNode events = body(response).get("events");
		List<String> kinds = events.valueStream().map(event -> event.get("kind").asString()).toList();
		assertThat(kinds).containsExactly("created", "password_changed", "wrong_password", "wrong_password",
				"wrong_password", "wrong_password", "locked", "unlocked", "wrong_password", "login_after_failures",
				"role_changed", "password_reset", "deactivated", "reactivated");
		String seeder = "Synthetic data seeder";
		assertThat(summary(events, 0)).isEqualTo("Created as reviewer by " + seeder
				+ ". The temporary password must be changed at the first login.");
		assertThat(summary(events, 1)).isEqualTo("Changed their own password; their sessions ended.");
		assertThat(summary(events, 2)).isEqualTo("Wrong password (1 in a row) at a login.");
		assertThat(summary(events, 6)).startsWith("Locked until ").endsWith("Z after 5 wrong passwords in a row at a login.");
		assertThat(summary(events, 7)).isEqualTo("Unlocked by " + seeder + "; the count of wrong passwords was reset.");
		assertThat(summary(events, 10)).isEqualTo("Role changed from reviewer to viewer by " + seeder
				+ "; the user's sessions ended.");
		assertThat(summary(events, 11)).isEqualTo("Password reset by " + seeder
				+ ": a temporary password that must be changed at the next login; the user's sessions ended.");
		assertThat(summary(events, 12)).isEqualTo("Deactivated by " + seeder + "; the user's sessions ended.");
		assertThat(events.get(2).get("actor").isNull()).isTrue();   // a failed login: nobody is logged in yet
		assertThat(events.get(1).get("actor").get("id").asString()).isEqualTo(user.id().toString());
		assertThat(response.body()).doesNotContain("password_hash").doesNotContain("$2a$");

		assertProblem(send("GET", "/api/admin/users/" + UUID.randomUUID() + "/history", null, admin.headers()),
				404, "user-not-found");
		Session reviewer = logins.login("reviewer.a@regbridge.local", HttpLogins.DEMO_PASSWORD);
		assertProblem(send("GET", "/api/admin/users/" + user.id() + "/history", null, reviewer.headers()),
				403, "access-denied");
	}

	@Test
	void theApiDocsAreGeneratedOnDemandForLoggedInPeopleOnlyAndShowTheAllowedCallers() {
		assertProblem(send("GET", "/v3/api-docs", null), 401, "unauthenticated");
		assertProblem(send("GET", "/v3/api-docs", null, "X-API-Key", HttpLogins.DEMO_API_KEY), 403, "access-denied");
		assertProblem(send("GET", "/swagger-ui.html", null), 401, "unauthenticated");

		Session viewer = logins.login("viewer@regbridge.local", HttpLogins.DEMO_PASSWORD);
		// warm-up only: springdoc builds the description on the first request (3-5 s, much longer on a machine that
		// is paging); the request the assertions use below has the normal 10 s like every other
		send(Duration.ofSeconds(60), "GET", "/v3/api-docs", null, viewer.headers());
		HttpResponse<String> docs = send("GET", "/v3/api-docs", null, viewer.headers());
		assertThat(docs.statusCode()).isEqualTo(200);
		JsonNode spec = body(docs);
		JsonNode paths = spec.get("paths");
		assertThat(paths.get("/api/mappings/{id}/history").get("get").get("description").asString())
				.endsWith("**Allowed callers:** viewer, reviewer, admin.");
		assertThat(paths.get("/api/suggestion-runs").get("post").get("description").asString())
				.endsWith("**Allowed callers:** service.");
		assertThat(paths.get("/api/auth/login").get("post").get("description").asString())
				.contains("anyone (no login needed)");
		assertThat(paths.get("/api/auth/login").get("post").get("security")).isEmpty();
		assertThat(paths.get("/api/mappings/{id}/approve").get("post").get("security").toString())
				.contains("session").contains("csrf");
		assertThat(spec.get("components").get("securitySchemes").get("apiKey").get("name").asString())
				.isEqualTo("X-API-Key");
		// every operation says who may call it
		paths.properties().forEach(path -> path.getValue().properties().forEach(operation ->
				assertThat(operation.getValue().get("description").asString()).as(path.getKey())
						.contains("**Allowed callers:**").doesNotContain("nobody")));

		HttpResponse<String> ui = send("GET", "/swagger-ui/index.html", null, viewer.headers());
		assertThat(ui.statusCode()).isEqualTo(200);
		// Swagger UI's pages only: inline styles allowed (its bundle inserts a style element); scripts stay 'self'
		assertThat(ui.headers().firstValue("Content-Security-Policy")).hasValue(SecurityConfig.SWAGGER_CSP);
		assertThat(SecurityConfig.SWAGGER_CSP).contains("style-src 'self' 'unsafe-inline'")
				.contains("script-src 'self';").doesNotContain("unsafe-eval");
	}

	@Test
	void theUiIsServedAtTheRootWithTheContentSecurityPolicy() {
		HttpResponse<String> root = send("GET", "/", null);
		assertThat(root.statusCode()).isEqualTo(200);
		assertThat(root.body()).contains("TEST-SPA-INDEX");
		assertThat(root.headers().firstValue("Content-Security-Policy")).hasValue(SecurityConfig.CSP);
		assertThat(send("GET", "/coverage", null).body()).contains("TEST-SPA-INDEX");
	}

	// ---------------------------------------------------------------------------------------------------------

	private record Created(UUID id, String email, String temporaryPassword) {
	}

	private Created createUser(String role) {
		String email = role + "-" + UUID.randomUUID() + "@example.in";
		HttpResponse<String> created = send("POST", "/api/admin/users",
				"{\"email\":\"" + email + "\",\"displayName\":\"Flow test " + role + "\",\"role\":\"" + role + "\"}",
				admin.headers());
		assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
		JsonNode body = body(created);
		assertThat(body.get("user").get("mustChangePassword").asBoolean()).isTrue();
		assertThat(created.headers().firstValue("Location")).hasValueSatisfying(
				location -> assertThat(location).endsWith("/api/admin/users/" + body.get("user").get("id").asString()));
		return new Created(UUID.fromString(body.get("user").get("id").asString()), email,
				body.get("temporaryPassword").asString());
	}

	/** Logs in with the temporary password and sets an own one; returns it. */
	private String changeTemporaryPassword(Created user) {
		Session temporary = logins.login(user.email(), user.temporaryPassword());
		String password = "own password " + UUID.randomUUID().toString().substring(0, 8);
		assertThat(send("POST", "/api/auth/password", "{\"currentPassword\":\"" + user.temporaryPassword()
				+ "\",\"newPassword\":\"" + password + "\"}", temporary.headers()).statusCode()).isEqualTo(204);
		return password;
	}

	private void deactivate(UUID userId) {
		assertThat(send("POST", "/api/admin/users/" + userId + "/deactivate", null, admin.headers()).statusCode())
				.isEqualTo(200);
	}

	private void post(String path, String jsonBody) {
		HttpResponse<String> response = send("POST", path, jsonBody, admin.headers());
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
	}

	private static String summary(JsonNode events, int index) {
		return events.get(index).get("summary").asString();
	}

	/** A secret shown once must not stay in a browser or proxy cache. */
	private static void assertNeverStored(HttpResponse<String> response) {
		assertThat(response.headers().allValues("Cache-Control")).as("Cache-Control")
				.anySatisfy(value -> assertThat(value).contains("no-store"));
	}

	private JsonNode adminGet(String path) {
		HttpResponse<String> response = send("GET", path, null, admin.headers());
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return body(response);
	}

	/** A login that must fail; returns the response body. */
	private String failedLogin(String email, String password) {
		HttpResponse<String> csrf = send("GET", "/api/auth/csrf", null);
		String token = HttpLogins.cookie(csrf, "XSRF-TOKEN");
		HttpResponse<String> login = send("POST", "/api/auth/login", credentials(email, password),
				"Cookie", "XSRF-TOKEN=" + token, "X-XSRF-TOKEN", token);
		assertProblem(login, 401, "login-failed");
		return login.body();
	}

	private static String credentials(String email, String password) {
		return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
	}

	private void assertProblem(HttpResponse<String> response, int status, String type) {
		assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
		assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
		assertThat(body(response).get("type").asString()).isEqualTo(PROBLEM + type);
	}

	private JsonNode body(HttpResponse<String> response) {
		return json.readTree(response.body());
	}

	private static String setCookie(HttpResponse<?> response, String name) {
		return response.headers().allValues("set-cookie").stream()
				.filter(header -> header.startsWith(name + "=") && !header.startsWith(name + "=;"))
				.reduce((first, last) -> last).orElseThrow();
	}

	private HttpResponse<String> send(String method, String path, String jsonBody, String... headers) {
		return send(Duration.ofSeconds(10), method, path, jsonBody, headers);
	}

	private HttpResponse<String> send(Duration timeout, String method, String path, String jsonBody,
			String... headers) {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.timeout(timeout)
				.method(method, jsonBody == null ? BodyPublishers.noBody() : BodyPublishers.ofString(jsonBody));
		if (jsonBody != null) {
			request.header("Content-Type", "application/json");
		}
		if (headers.length > 0) {
			request.headers(headers);
		}
		try {
			return http.send(request.build(), BodyHandlers.ofString());
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}
}
