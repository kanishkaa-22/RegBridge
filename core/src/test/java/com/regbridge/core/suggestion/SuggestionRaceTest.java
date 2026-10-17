package com.regbridge.core.suggestion;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Two runs submit the same pair at the same moment over HTTP; both transactions commit (safe in the throwaway
 * container). Exactly one creates the suggestion; the other reports pair_exists naming it.
 * <p>
 * Isolation: it commits only its own runs and suggestions, on pairs nobody else uses, and a reviewer then
 * rejects each suggestion, so the shared pending queue stays as the seed left it.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@WithPostgres
class SuggestionRaceTest {

	private static final int ROUNDS = 3;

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
	void exactlyOneOfTwoSimultaneousRunsCreatesTheSuggestion() throws Exception {
		UUID aiService = userId("ai-service@regbridge.local");
		UUID reviewerB = userId("reviewer.b@regbridge.local");
		logins().warmUp(aiService, reviewerB);
		List<Map<String, Object>> pairs = jdbc.queryForList("""
				select r.id as requirement_id, a.id as artifact_id
				from requirement r join artifact a on a.is_synthetic
				where r.is_current and r.is_synthetic
				  and (a.expiration_date is null or a.expiration_date > current_date)
				  and not exists (select 1 from mapping m where m.requirement_id = r.id and m.artifact_id = a.id)
				  and not exists (select 1 from applicability_decision d where d.requirement_id = r.id
				                  and d.product_id = a.product_id and d.kind = 'not_applicable')
				order by r.section desc, a.artifact_code desc, a.version desc limit ?""", ROUNDS);
		assertThat(pairs).hasSize(ROUNDS);

		for (int round = 1; round <= ROUNDS; round++) {
			String context = "round " + round;
			Map<String, Object> pair = pairs.get(round - 1);
			String body = """
					{"model": {"name": "synthetic-mapper", "version": "race-%d"},
					 "suggestions": [{"requirementId": "%s", "artifactId": "%s", "confidence": 0.5,
					                  "rationale": "[FICTITIOUS] race round %d"}]}"""
					.formatted(round, pair.get("requirement_id"), pair.get("artifact_id"), round);
			CyclicBarrier start = new CyclicBarrier(2);
			Future<HttpResponse<String>> one = threads.submit(() -> {
				start.await();
				return http.send(post("/api/suggestion-runs", aiService, body), BodyHandlers.ofString());
			});
			Future<HttpResponse<String>> two = threads.submit(() -> {
				start.await();
				return http.send(post("/api/suggestion-runs", aiService, body), BodyHandlers.ofString());
			});
			List<HttpResponse<String>> responses = List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));

			assertThat(responses).extracting(HttpResponse::statusCode).as(context).containsOnly(201);
			List<UUID> mappings = jdbc.queryForList("select id from mapping where requirement_id = ? and artifact_id = ?",
					UUID.class, pair.get("requirement_id"), pair.get("artifact_id"));
			assertThat(mappings).as(context + ": one suggestion for the pair").hasSize(1);
			UUID created = mappings.getFirst();
			assertThat(responses).extracting(HttpResponse::body).as(context)
					.anySatisfy(b -> assertThat(b).contains("\"result\":\"created\"").contains("\"mappingId\":\"" + created + "\""))
					.anySatisfy(b -> assertThat(b).contains("\"reason\":\"pair_exists\"")
							.contains("\"existingMappingId\":\"" + created + "\""));

			// clean-up: a reviewer rejects it (the pending queue stays as the seed left it)
			HttpResponse<String> rejection = http.send(post("/api/mappings/" + created + "/reject", reviewerB,
					"{\"comment\":\"Race test clean-up.\"}"), BodyHandlers.ofString());
			assertThat(rejection.statusCode()).as(context).isEqualTo(200);
		}
	}

	private HttpRequest post(String path, UUID user, String json) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.timeout(Duration.ofSeconds(10))
				.headers(logins().headersFor(user))
				.header("Content-Type", "application/json")
				.POST(BodyPublishers.ofString(json))
				.build();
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
