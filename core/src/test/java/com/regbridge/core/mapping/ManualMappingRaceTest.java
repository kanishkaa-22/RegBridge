package com.regbridge.core.mapping;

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
 * Two reviewers create the same manual mapping at the same moment over HTTP; both transactions
 * commit (safe in the throwaway container). Exactly one 201, one 409 naming the winner's mapping.
 * <p>
 * Isolation: it commits only the mappings it creates, on pairs nobody uses, and the other reviewer
 * then approves each one (maker-checker over HTTP), so the shared pending queue stays seed-only.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@WithPostgres
class ManualMappingRaceTest {

	private static final int ROUNDS = 5;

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
	void exactlyOneOfTwoSimultaneousCreatesWinsAndOnlyTheOtherReviewerMayDecideIt() throws Exception {
		UUID reviewerA = userId("reviewer.a@regbridge.local");
		UUID reviewerB = userId("reviewer.b@regbridge.local");
		logins().warmUp(reviewerA, reviewerB);
		List<Map<String, Object>> pairs = jdbc.queryForList("""
				select r.id as requirement_id, a.id as artifact_id
				from requirement r join artifact a on a.is_synthetic
				where r.is_current and r.is_synthetic
				  and (a.expiration_date is null or a.expiration_date > current_date)
				  and not exists (select 1 from mapping m where m.requirement_id = r.id and m.artifact_id = a.id)
				order by r.section desc, a.artifact_code desc, a.version desc limit ?""", ROUNDS);
		assertThat(pairs).hasSize(ROUNDS);
		int aWon = 0;

		for (int round = 0; round < ROUNDS; round++) {
			String body = "{\"requirementId\":\"%s\",\"artifactId\":\"%s\",\"note\":\"race round %d\"}"
					.formatted(pairs.get(round).get("requirement_id"), pairs.get(round).get("artifact_id"), round + 1);
			CyclicBarrier start = new CyclicBarrier(2);
			Future<HttpResponse<String>> byA = threads.submit(() -> {
				start.await();
				return http.send(post("/api/mappings", reviewerA, body), BodyHandlers.ofString());
			});
			Future<HttpResponse<String>> byB = threads.submit(() -> {
				start.await();
				return http.send(post("/api/mappings", reviewerB, body), BodyHandlers.ofString());
			});
			HttpResponse<String> responseA = byA.get(15, TimeUnit.SECONDS);
			HttpResponse<String> responseB = byB.get(15, TimeUnit.SECONDS);
			String context = "round " + (round + 1);

			assertThat(List.of(responseA.statusCode(), responseB.statusCode())).as(context)
					.containsExactlyInAnyOrder(201, 409);
			boolean aWins = responseA.statusCode() == 201;
			HttpResponse<String> created = aWins ? responseA : responseB;
			HttpResponse<String> refused = aWins ? responseB : responseA;
			UUID winner = aWins ? reviewerA : reviewerB;
			UUID other = aWins ? reviewerB : reviewerA;

			String location = created.headers().firstValue("Location").orElseThrow();
			UUID mappingId = UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
			assertThat(location).as(context).endsWith("/api/mappings/" + mappingId);
			assertThat(refused.body()).as(context)
					.contains("urn:regbridge:problem:mapping-already-exists")
					.contains("\"existingMappingId\":\"" + mappingId + "\"");

			List<Map<String, Object>> audit = jdbc.queryForList("""
					select action::text as action, actor_id from audit_log
					where table_name = 'mapping' and row_pk->>'id' = ? order by id""", mappingId.toString());
			assertThat(audit).as(context + ": exactly one committed insert, by the winner").singleElement()
					.satisfies(row -> {
						assertThat(row.get("action")).isEqualTo("INSERT");
						assertThat(row.get("actor_id")).isEqualTo(winner);
					});

			// Maker-checker over HTTP: the creator can't approve; the other reviewer can.
			HttpResponse<String> selfApproval = http.send(post("/api/mappings/" + mappingId + "/approve", winner, null),
					BodyHandlers.ofString());
			assertThat(selfApproval.statusCode()).as(context).isEqualTo(403);
			assertThat(selfApproval.body()).contains("urn:regbridge:problem:maker-checker");
			HttpResponse<String> approval = http.send(post("/api/mappings/" + mappingId + "/approve", other, null),
					BodyHandlers.ofString());
			assertThat(approval.statusCode()).as(context).isEqualTo(200);
			if (aWins) {
				aWon++;
			}
		}
		System.out.printf("Manual mapping race: %d rounds, Reviewer A won %d, Reviewer B won %d%n",
				ROUNDS, aWon, ROUNDS - aWon);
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
