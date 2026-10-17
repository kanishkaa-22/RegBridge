package com.regbridge.core.testsupport;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Real authentication for tests over HTTP (RANDOM_PORT), as a browser or the AI service does it: a person gets the
 * CSRF cookie, logs in with the demo password and then sends the session cookie plus the (rotated) CSRF token; a
 * service account sends the demo API key. One login per user and instance; use only seed users (synthetic).
 */
public final class HttpLogins {

	public static final String DEMO_PASSWORD = "RegBridge-Demo-2026";
	public static final String DEMO_API_KEY = "rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc";

	private final HttpClient http;
	private final String base;
	private final JdbcTemplate jdbc;
	private final Map<UUID, String[]> headers = new ConcurrentHashMap<>();

	public HttpLogins(HttpClient http, int port, JdbcTemplate jdbc) {
		this.http = http;
		this.base = "http://localhost:" + port;
		this.jdbc = jdbc;
	}

	/** Header name/value pairs for HttpRequest.Builder.headers(...): the user's session and CSRF token, or API key. */
	public String[] headersFor(UUID userId) {
		return headers.computeIfAbsent(userId, this::authenticate);
	}

	/** Logs these users in now, so a race doesn't start with one thread still logging in. */
	public void warmUp(UUID... userIds) {
		for (UUID userId : userIds) {
			headersFor(userId);
		}
	}

	private String[] authenticate(UUID userId) {
		Map<String, Object> user = jdbc.queryForMap("select email, role from app_user where id = ?", userId);
		if ("service".equals(user.get("role"))) {
			return new String[] { "X-API-Key", DEMO_API_KEY };
		}
		Session session = login((String) user.get("email"), DEMO_PASSWORD);
		return session.headers();
	}

	/** A logged-in session: send headers() with every request. */
	public record Session(String sessionId, String csrfToken) {

		public String[] headers() {
			return new String[] { "Cookie", "REGBRIDGE_SESSION=" + sessionId + "; XSRF-TOKEN=" + csrfToken,
					"X-XSRF-TOKEN", csrfToken };
		}
	}

	public Session login(String email, String password) {
		HttpResponse<String> csrf = send(HttpRequest.newBuilder(URI.create(base + "/api/auth/csrf")).GET().build());
		String token = cookie(csrf, "XSRF-TOKEN");
		HttpResponse<String> login = send(HttpRequest.newBuilder(URI.create(base + "/api/auth/login"))
				.header("Cookie", "XSRF-TOKEN=" + token).header("X-XSRF-TOKEN", token)
				.header("Content-Type", "application/json")
				.POST(BodyPublishers.ofString("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
				.build());
		if (login.statusCode() != 200) {
			throw new IllegalStateException("Login of " + email + " failed: " + login.statusCode() + " " + login.body());
		}
		return new Session(cookie(login, "REGBRIDGE_SESSION"), cookie(login, "XSRF-TOKEN"));
	}

	/** The last non-empty value the response set for this cookie (a rotation clears the old one first). */
	public static String cookie(HttpResponse<?> response, String name) {
		String value = null;
		for (String header : response.headers().allValues("set-cookie")) {
			String pair = header.split(";", 2)[0];
			int equals = pair.indexOf('=');
			if (equals > 0 && pair.substring(0, equals).strip().equals(name) && equals < pair.length() - 1) {
				value = pair.substring(equals + 1).strip();
			}
		}
		if (value == null) {
			throw new IllegalStateException("No " + name + " cookie in " + response.headers().allValues("set-cookie"));
		}
		return value;
	}

	private HttpResponse<String> send(HttpRequest request) {
		try {
			return http.send(HttpRequest.newBuilder(request, (name, value) -> true).timeout(Duration.ofSeconds(10))
					.build(), BodyHandlers.ofString());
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
