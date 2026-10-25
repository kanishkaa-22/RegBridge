package com.regbridge.core.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;

import com.regbridge.core.testsupport.HttpLogins;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * The session cookie's name is a setting (REGBRIDGE_SESSION_COOKIE), so the real instance's session can't overwrite
 * the synthetic one's in the same browser: login sets it, requests are recognised only by it, logout clears it, and
 * the API description names it. Over real HTTP; its own context (a different cookie name).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = "server.servlet.session.cookie.name=" + SessionCookieNameTest.REAL_COOKIE)
@WithPostgres
class SessionCookieNameTest {

	static final String REAL_COOKIE = "REGBRIDGE_SESSION_REAL";

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	@LocalServerPort
	private int port;

	@Test
	void loginRequestsAndLogoutUseTheConfiguredName() throws Exception {
		String token = HttpLogins.cookie(send("GET", "/api/auth/csrf", null), "XSRF-TOKEN");
		HttpResponse<String> login = send("POST", "/api/auth/login",
				"{\"email\":\"reviewer.a@regbridge.local\",\"password\":\"" + HttpLogins.DEMO_PASSWORD + "\"}",
				"Cookie", "XSRF-TOKEN=" + token, "X-XSRF-TOKEN", token);
		assertThat(login.statusCode()).isEqualTo(200);
		List<String> setCookies = login.headers().allValues("set-cookie");
		assertThat(setCookies).anyMatch(header -> header.startsWith(REAL_COOKIE + "=") && header.contains("HttpOnly"))
				.noneMatch(header -> header.startsWith("REGBRIDGE_SESSION="));
		String session = HttpLogins.cookie(login, REAL_COOKIE);
		String rotated = HttpLogins.cookie(login, "XSRF-TOKEN");

		assertThat(send("GET", "/api/auth/me", null, "Cookie", REAL_COOKIE + "=" + session).statusCode()).isEqualTo(200);
		// the same session id under the synthetic instance's name means nothing here
		assertThat(send("GET", "/api/auth/me", null, "Cookie", "REGBRIDGE_SESSION=" + session).statusCode())
				.isEqualTo(401);

		// warm-up only (the first request builds the description; see AuthenticationFlowTest), then the normal 10 s
		send(Duration.ofSeconds(60), "GET", "/v3/api-docs", null, "Cookie", REAL_COOKIE + "=" + session);
		HttpResponse<String> docs = send("GET", "/v3/api-docs", null, "Cookie", REAL_COOKIE + "=" + session);
		assertThat(docs.body()).contains("\"name\":\"" + REAL_COOKIE + "\"")
				.contains("session cookie " + REAL_COOKIE);

		HttpResponse<String> logout = send("POST", "/api/auth/logout", null,
				"Cookie", REAL_COOKIE + "=" + session + "; XSRF-TOKEN=" + rotated, "X-XSRF-TOKEN", rotated);
		assertThat(logout.statusCode()).isEqualTo(204);
		assertThat(logout.headers().allValues("set-cookie"))
				.anyMatch(header -> header.startsWith(REAL_COOKIE + "=;")
						&& header.contains("Expires=Thu, 01 Jan 1970"));
		assertThat(send("GET", "/api/auth/me", null, "Cookie", REAL_COOKIE + "=" + session).statusCode()).isEqualTo(401);
	}

	private HttpResponse<String> send(String method, String path, String jsonBody, String... headers)
			throws Exception {
		return send(Duration.ofSeconds(10), method, path, jsonBody, headers);
	}

	private HttpResponse<String> send(Duration timeout, String method, String path, String jsonBody,
			String... headers) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.timeout(timeout)
				.method(method, jsonBody == null ? BodyPublishers.noBody() : BodyPublishers.ofString(jsonBody));
		if (jsonBody != null) {
			request.header("Content-Type", "application/json");
		}
		if (headers.length > 0) {
			request.headers(headers);
		}
		return http.send(request.build(), BodyHandlers.ofString());
	}
}
