package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.regbridge.core.testsupport.HttpLogins;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Over HTTP, both transactions commit (safe in the throwaway container):
 * <ol>
 * <li>Two reviewers upload the same bytes at the same moment: one 201, one 409 naming the stored document.</li>
 * <li>Two reviewers confirm the same import at the same moment: one 200, one 409; the requirements exist once.</li>
 * </ol>
 * Isolation: each round commits only its own synthetic document and a NEW regulation that takes effect in
 * 2099, so it adds no coverage cells and no change-impact items for the other tests.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@WithPostgres
class ImportRaceTest {

	private static final int ROUNDS = 2;

	private static ExecutorService threads;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	@LocalServerPort
	private int port;

	private HttpLogins logins;

	@Autowired
	private JdbcTemplate jdbc;

	@BeforeAll
	static void startThreads() {
		threads = Executors.newFixedThreadPool(2);
	}

	@AfterAll
	static void stopThreads() {
		threads.shutdownNow();
	}

	@Test
	void oneOfTwoSimultaneousUploadsAndOneOfTwoSimultaneousConfirmationsWin() throws Exception {
		UUID reviewerA = userId("reviewer.a@regbridge.local");
		UUID reviewerB = userId("reviewer.b@regbridge.local");
		UUID admin = userId("seed-bot@regbridge.local");
		logins().warmUp(reviewerA, reviewerB, admin);

		for (int round = 1; round <= ROUNDS; round++) {
			String context = "round " + round;
			// the document holds the item's text, so the verbatim check finds it and the confirmation needs no sign-off
			byte[] document = ("[FICTITIOUS TEXT FOR TESTING] Race circular " + UUID.randomUUID()
					+ " Para 1 [FICTITIOUS TEXT FOR TESTING] Zyxqv race item.").getBytes(StandardCharsets.UTF_8);

			// 1. Simultaneous uploads of the same bytes
			List<HttpResponse<String>> uploads = race(() -> upload(reviewerA, document), () -> upload(reviewerB, document));
			assertThat(uploads).extracting(HttpResponse::statusCode).as(context).containsExactlyInAnyOrder(201, 409);
			HttpResponse<String> stored = uploads.get(uploads.get(0).statusCode() == 201 ? 0 : 1);
			UUID documentId = idFrom(stored);
			assertThat(uploads.get(uploads.get(0).statusCode() == 201 ? 1 : 0).body()).as(context)
					.contains("urn:regbridge:problem:document-already-exists")
					.contains("\"existingDocumentId\":\"" + documentId + "\"");

			// 2. A proposes a new regulation (in effect from 2099); B and the admin confirm at the same moment
			String citation = "SYN-IRA/RACE/" + UUID.randomUUID();
			HttpResponse<String> created = http.send(post("/api/imports", reviewerA, """
					{"documentId": "%s", "newRegulation": {"regulatorCode": "SYN-IRA", "citation": "%s",
					 "title": "[FICTITIOUS] Race circular", "effectiveDate": "2099-01-01",
					 "url": "https://regulator.example.invalid/race"},
					 "items": [{"section": "Para 1", "verbatimText": "[FICTITIOUS TEXT FOR TESTING] Zyxqv race item."}]}"""
					.formatted(documentId, citation)), BodyHandlers.ofString());
			assertThat(created.statusCode()).as(context + ": " + created.body()).isEqualTo(201);
			UUID batchId = idFrom(created);
			List<HttpResponse<String>> confirmations = race(
					() -> http.send(post("/api/imports/" + batchId + "/confirm", reviewerB, null), BodyHandlers.ofString()),
					() -> http.send(post("/api/imports/" + batchId + "/confirm", admin, null), BodyHandlers.ofString()));
			assertThat(confirmations).extracting(HttpResponse::statusCode).as(context).containsExactlyInAnyOrder(200, 409);
			assertThat(confirmations).filteredOn(r -> r.statusCode() == 409).singleElement()
					.satisfies(r -> assertThat(r.body()).contains("urn:regbridge:problem:import-already-decided"));
			assertThat(jdbc.queryForObject("select count(*) from requirement where import_batch_id = ?", Integer.class, batchId))
					.as(context + ": the requirement was written once").isEqualTo(1);
			assertThat(jdbc.queryForObject("select count(*) from regulation where citation = ?", Integer.class, citation))
					.isEqualTo(1);
		}
	}

	private HttpResponse<String> upload(UUID user, byte[] content) throws Exception {
		String boundary = "----regbridge" + UUID.randomUUID();
		byte[] head = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"sourceUrl\"\r\n\r\n"
				+ "https://regulator.example.invalid/race\r\n--" + boundary
				+ "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"race.txt\"\r\n"
				+ "Content-Type: text/plain\r\n\r\n").getBytes(StandardCharsets.UTF_8);
		byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/documents"))
				.timeout(Duration.ofSeconds(10))
				.headers(logins().headersFor(user))
				.header("Content-Type", "multipart/form-data; boundary=" + boundary)
				.POST(BodyPublishers.ofByteArrays(List.of(head, content, tail)))
				.build();
		return http.send(request, BodyHandlers.ofString());
	}

	private List<HttpResponse<String>> race(Callable<HttpResponse<String>> first, Callable<HttpResponse<String>> second)
			throws Exception {
		CyclicBarrier start = new CyclicBarrier(2);
		Future<HttpResponse<String>> one = threads.submit(() -> {
			start.await();
			return first.call();
		});
		Future<HttpResponse<String>> two = threads.submit(() -> {
			start.await();
			return second.call();
		});
		return List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
	}

	private static UUID idFrom(HttpResponse<String> response) {
		String location = response.headers().firstValue("Location").orElseThrow();
		return UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
	}

	private HttpRequest post(String path, UUID user, String json) {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.timeout(Duration.ofSeconds(10))
				.headers(logins().headersFor(user));
		if (json == null) {
			return request.POST(BodyPublishers.noBody()).build();
		}
		return request.header("Content-Type", "application/json").POST(BodyPublishers.ofString(json)).build();
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}

	/** Real login (session + CSRF token) for people, the demo API key for the AI service. */
	private HttpLogins logins() {
		if (logins == null) {
			logins = new HttpLogins(http, port, jdbc);
		}
		return logins;
	}
}
