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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.testsupport.HttpLogins;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;

/**
 * Which address the login rate limit counts, over real HTTP (Tomcat, so a RemoteIpValve would apply if configured):
 * always the TCP peer. A client that sends a new X-Forwarded-For or Forwarded header with every attempt still hits
 * the limit. Own context with a limit of 3 per minute; only unknown emails, so no account changes.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "regbridge.security.login-attempts-per-minute=3")
@WithPostgres
class LoginClientAddressTest {

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	@LocalServerPort
	private int port;

	@Autowired
	private Environment environment;

	@Test
	void forwardedHeadersAreNotTrustedForTheClientAddress() throws Exception {
		assertThat(environment.getProperty("server.forward-headers-strategy")).isEqualToIgnoringCase("none");

		List<Integer> statuses = new ArrayList<>();
		for (int i = 1; i <= 4; i++) {
			statuses.add(login(i, "X-Forwarded-For", "203.0.113." + i, "Forwarded", "for=198.51.100." + i,
					"X-Real-IP", "192.0.2." + i).statusCode());
		}
		// three attempts allowed (each a failed login), the fourth refused although every "address" differed
		assertThat(statuses).containsExactly(401, 401, 401, 429);
	}

	private HttpResponse<String> login(int attempt, String... spoofed) throws IOException, InterruptedException {
		HttpResponse<String> csrf = http.send(HttpRequest.newBuilder(URI.create(base() + "/api/auth/csrf")).GET().build(),
				BodyHandlers.ofString());
		String token = HttpLogins.cookie(csrf, "XSRF-TOKEN");
		HttpRequest request = HttpRequest.newBuilder(URI.create(base() + "/api/auth/login"))
				.timeout(Duration.ofSeconds(10))
				.header("Cookie", "XSRF-TOKEN=" + token).header("X-XSRF-TOKEN", token)
				.header("Content-Type", "application/json")
				.headers(spoofed)
				.POST(BodyPublishers.ofString("{\"email\":\"nobody-" + UUID.randomUUID() + "@example.in\","
						+ "\"password\":\"attempt " + attempt + "\"}"))
				.build();
		return http.send(request, BodyHandlers.ofString());
	}

	private String base() {
		return "http://localhost:" + port;
	}
}
