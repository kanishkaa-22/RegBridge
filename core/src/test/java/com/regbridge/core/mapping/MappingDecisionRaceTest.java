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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The real race: two reviewers decide the same mapping at the same moment over HTTP, and both
 * transactions COMMIT (safe in the throwaway container). Exactly one must win.
 * <p>
 * Isolation: it commits, so it never touches seed rows. Each round creates its own pending
 * mapping on a (requirement, artifact) pair the seed doesn't use, and decides every one it
 * creates, so the shared pending queue is unchanged for other test classes.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@WithPostgres
class MappingDecisionRaceTest {

	private static final int ROUNDS = 10;

	private static ExecutorService threads;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	@LocalServerPort
	private int port;

	private HttpLogins logins;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@BeforeAll
	static void startThreads() {
		threads = Executors.newFixedThreadPool(2);
	}

	@AfterAll
	static void stopThreads() {
		threads.shutdownNow();
	}

	@Test
	void exactlyOneOfTwoSimultaneousCommittedDecisionsWins() throws Exception {
		UUID seeder = userId("seed-bot@regbridge.local");
		UUID reviewerA = userId("reviewer.a@regbridge.local");
		UUID reviewerB = userId("reviewer.b@regbridge.local");
		logins().warmUp(seeder, reviewerA, reviewerB);
		List<UUID> mappings = createPendingMappings(ROUNDS, seeder);
		int approveWon = 0;

		for (int round = 0; round < ROUNDS; round++) {
			UUID mapping = mappings.get(round);
			CyclicBarrier start = new CyclicBarrier(2);   // both threads fire together
			Future<HttpResponse<String>> approve = threads.submit(() -> {
				start.await();
				return http.send(decision(mapping, "approve", reviewerA, null), BodyHandlers.ofString());
			});
			Future<HttpResponse<String>> reject = threads.submit(() -> {
				start.await();
				return http.send(decision(mapping, "reject", reviewerB, "Race test: wrong artifact."),
						BodyHandlers.ofString());
			});
			HttpResponse<String> approveResponse = approve.get(15, TimeUnit.SECONDS);
			HttpResponse<String> rejectResponse = reject.get(15, TimeUnit.SECONDS);

			String context = "round " + (round + 1) + ", mapping " + mapping;
			assertThat(List.of(approveResponse.statusCode(), rejectResponse.statusCode())).as(context)
					.containsExactlyInAnyOrder(200, 409);

			boolean approveWins = approveResponse.statusCode() == 200;
			HttpResponse<String> loser = approveWins ? rejectResponse : approveResponse;
			String winnerName = approveWins ? "Synthetic Reviewer A" : "Synthetic Reviewer B";
			assertThat(loser.body()).as(context)
					.contains("urn:regbridge:problem:mapping-already-decided")
					.contains(winnerName);

			assertThat(jdbc.queryForObject("select status::text from mapping where id = ?", String.class, mapping))
					.as(context).isEqualTo(approveWins ? "approved" : "rejected");

			List<Map<String, Object>> audit = jdbc.queryForList("""
					select actor_id, new_data->>'status' as new_status from audit_log
					where table_name = 'mapping' and action = 'UPDATE' and row_pk->>'id' = ?""",
					mapping.toString());
			assertThat(audit).as(context + ": exactly one committed decision").singleElement().satisfies(row -> {
				assertThat(row.get("actor_id")).isEqualTo(approveWins ? reviewerA : reviewerB);
				assertThat(row.get("new_status")).isEqualTo(approveWins ? "approved" : "rejected");
			});
			if (approveWins) {
				approveWon++;
			}
		}
		System.out.printf("Race test: %d rounds, approve (Reviewer A) won %d, reject (Reviewer B) won %d%n",
				ROUNDS, approveWon, ROUNDS - approveWon);
	}

	private HttpRequest decision(UUID mapping, String action, UUID user, String comment) {
		HttpRequest.Builder request = HttpRequest
				.newBuilder(URI.create("http://localhost:" + port + "/api/mappings/" + mapping + "/" + action))
				.timeout(Duration.ofSeconds(10))
				.headers(logins().headersFor(user));
		if (comment == null) {
			return request.POST(BodyPublishers.noBody()).build();
		}
		return request.header("Content-Type", "application/json")
				.POST(BodyPublishers.ofString("{\"comment\":\"" + comment + "\"}"))
				.build();
	}

	/** Committed test data: fresh pending mappings on (requirement, artifact) pairs the seed doesn't use. */
	private List<UUID> createPendingMappings(int count, UUID createdBy) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, createdBy.toString());
			List<Map<String, Object>> pairs = jdbc.queryForList("""
					select r.id as requirement_id, a.id as artifact_id
					from requirement r join artifact a on a.is_synthetic
					where r.is_synthetic and r.is_current
					  and not exists (select 1 from mapping m where m.requirement_id = r.id and m.artifact_id = a.id)
					order by r.section, a.artifact_code, a.version
					limit ?""", count);
			assertThat(pairs).hasSize(count);
			return pairs.stream()
					.map(pair -> jdbc.queryForObject("""
							insert into mapping (requirement_id, artifact_id, status, origin, created_by, is_synthetic)
							values (?, ?, 'pending', 'manual', ?, true) returning id""",
							UUID.class, pair.get("requirement_id"), pair.get("artifact_id"), createdBy))
					.toList();
		});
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
