package com.regbridge.core.impact;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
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
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Two reviewers carry the same approved mapping forward at the same moment over HTTP; both transactions
 * commit (safe in the throwaway container). Exactly one 201, one 409 naming the winner's mapping.
 * <p>
 * Isolation: each round first commits its OWN source (an approved mapping on the superseded 11(3) wording
 * to an artifact family the other tests don't carry forward), and ends with the other reviewer rejecting
 * the carried-forward mapping. A rejection changes no coverage status: these cells already have a pending
 * grievance-guideline suggestion.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@WithPostgres
class CarryForwardRaceTest {

	private static final List<String> FAMILIES = List.of("CGL-W01", "CGL-R01", "CVP-W01");

	private static ExecutorService threads;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	@LocalServerPort
	private int port;

	private HttpLogins logins;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private TransactionTemplate transactions;

	@BeforeAll
	static void startThreads() {
		threads = Executors.newFixedThreadPool(2);
	}

	@AfterAll
	static void stopThreads() {
		threads.shutdownNow();
	}

	@Test
	void exactlyOneOfTwoSimultaneousCarryForwardsWinsAndTheOtherReviewerDecidesIt() throws Exception {
		UUID reviewerA = userId("reviewer.a@regbridge.local");
		UUID reviewerB = userId("reviewer.b@regbridge.local");
		logins().warmUp(reviewerA, reviewerB);

		for (String family : FAMILIES) {
			UUID source = commitApprovedOldWordingMapping(family, reviewerB);
			CyclicBarrier start = new CyclicBarrier(2);
			String path = "/api/mappings/" + source + "/carry-forward";
			Future<HttpResponse<String>> byA = threads.submit(() -> {
				start.await();
				return http.send(post(path, reviewerA, "{\"note\":\"race " + family + "\"}"), BodyHandlers.ofString());
			});
			Future<HttpResponse<String>> byB = threads.submit(() -> {
				start.await();
				return http.send(post(path, reviewerB, "{\"note\":\"race " + family + "\"}"), BodyHandlers.ofString());
			});
			HttpResponse<String> responseA = byA.get(15, TimeUnit.SECONDS);
			HttpResponse<String> responseB = byB.get(15, TimeUnit.SECONDS);

			assertThat(List.of(responseA.statusCode(), responseB.statusCode())).as(family)
					.containsExactlyInAnyOrder(201, 409);
			boolean aWins = responseA.statusCode() == 201;
			UUID winner = aWins ? reviewerA : reviewerB;
			UUID other = aWins ? reviewerB : reviewerA;
			String location = (aWins ? responseA : responseB).headers().firstValue("Location").orElseThrow();
			UUID created = UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
			assertThat((aWins ? responseB : responseA).body()).as(family)
					.contains("urn:regbridge:problem:mapping-already-exists")
					.contains("\"existingMappingId\":\"" + created + "\"");
			assertThat(jdbc.queryForObject("select carried_forward_from from mapping where id = ?", UUID.class, created))
					.isEqualTo(source);
			assertThat(jdbc.queryForList("""
					select actor_id from audit_log where table_name = 'mapping'
					  and row_pk = jsonb_build_object('id', ?::text) order by id""", UUID.class, created.toString()))
					.as(family + ": one committed insert, by the winner").containsExactly(winner);

			// Maker-checker over HTTP: the winner can't decide it; the other reviewer rejects it (clean-up)
			HttpResponse<String> self = http.send(post("/api/mappings/" + created + "/approve", winner, null),
					BodyHandlers.ofString());
			assertThat(self.statusCode()).as(family).isEqualTo(403);
			HttpResponse<String> rejection = http.send(post("/api/mappings/" + created + "/reject", other,
					"{\"comment\":\"Race test clean-up.\"}"), BodyHandlers.ofString());
			assertThat(rejection.statusCode()).as(family).isEqualTo(200);
			assertThat(jdbc.queryForObject("select progress from change_impacts(current_date, 90) where item_id = ?",
					String.class, source)).as(family).isEqualTo("rejected");
		}
	}

	/** Commits our own source: the seeder proposes (manual), the reviewer approves, on the superseded 11(3) wording. */
	private UUID commitApprovedOldWordingMapping(String family, UUID reviewer) {
		return transactions.execute(status -> {
			UUID seeder = userId("seed-bot@regbridge.local");
			jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, seeder.toString());
			UUID id = jdbc.queryForObject("""
					insert into mapping (requirement_id, artifact_id, status, origin, created_by, is_synthetic)
					select r.id, a.id, 'pending', 'manual', ?, true
					from requirement r, artifact a
					where r.section = 'Regulation 11(3)' and not r.is_current and a.artifact_code = ? and a.version = 1
					returning id""", UUID.class, seeder, family);
			jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, reviewer.toString());
			jdbc.update("update mapping set status = 'approved', reviewer_id = ?, reviewed_at = now() where id = ?",
					reviewer, id);
			return id;
		});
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
