package com.regbridge.core.applicability;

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
 * <li>Two reviewers propose "not applicable" for the same pair at the same moment: exactly one 201,
 * one 409 naming the winner's decision (per-pair advisory lock).</li>
 * <li>Two other reviewers confirm it at the same moment: exactly one 200, one 409 (row lock).</li>
 * </ol>
 * Isolation: it commits only its own records, on pairs without any decision, and ends each round by
 * withdrawing the decision (withdrawal confirmed by someone else), so every cell's coverage is back to
 * what the seed says.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@WithPostgres
class ApplicabilityRaceTest {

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
	void oneOfTwoSimultaneousProposalsAndOneOfTwoSimultaneousConfirmationsWin() throws Exception {
		UUID reviewerA = userId("reviewer.a@regbridge.local");
		UUID reviewerB = userId("reviewer.b@regbridge.local");
		UUID admin = userId("seed-bot@regbridge.local");
		logins().warmUp(reviewerA, reviewerB, admin);
		List<Map<String, Object>> pairs = jdbc.queryForList("""
				select r.id as requirement_id, p.id as product_id
				from requirement r join regulation g on g.id = r.regulation_id
				join product p on p.is_synthetic
				where r.is_current and r.is_synthetic
				  and (g.effective_date is null or g.effective_date <= current_date)
				  and (g.repealed_date is null or g.repealed_date > current_date)
				  and not exists (select 1 from applicability_decision d where d.requirement_id = r.id and d.product_id = p.id)
				order by r.section desc, p.code desc limit ?""", ROUNDS);
		assertThat(pairs).hasSize(ROUNDS);

		for (int round = 0; round < ROUNDS; round++) {
			String context = "round " + (round + 1);
			Object requirement = pairs.get(round).get("requirement_id");
			Object product = pairs.get(round).get("product_id");
			String before = applicability(requirement, product);
			String body = "{\"requirementId\":\"%s\",\"productId\":\"%s\",\"reason\":\"race round %d\"}"
					.formatted(requirement, product, round + 1);

			// 1. Two simultaneous proposals
			List<HttpResponse<String>> proposals = race(
					() -> http.send(post("/api/applicability", reviewerA, body), BodyHandlers.ofString()),
					() -> http.send(post("/api/applicability", reviewerB, body), BodyHandlers.ofString()));
			assertThat(proposals).extracting(HttpResponse::statusCode).as(context).containsExactlyInAnyOrder(201, 409);
			boolean aWins = proposals.get(0).statusCode() == 201;
			HttpResponse<String> created = proposals.get(aWins ? 0 : 1);
			UUID proposer = aWins ? reviewerA : reviewerB;
			UUID other = aWins ? reviewerB : reviewerA;
			String location = created.headers().firstValue("Location").orElseThrow();
			UUID decisionId = UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
			assertThat(location).as(context).endsWith("/api/applicability/" + decisionId);
			assertThat(proposals.get(aWins ? 1 : 0).body()).as(context)
					.contains("urn:regbridge:problem:applicability-decision-exists")
					.contains("\"existingDecisionId\":\"" + decisionId + "\"");
			assertThat(auditActors(decisionId)).as(context + ": one committed insert, by the winner")
					.containsExactly(proposer);

			// 2. The proposer can't confirm; two others confirm at the same moment
			HttpResponse<String> self = http.send(post("/api/applicability/" + decisionId + "/confirm", proposer, null),
					BodyHandlers.ofString());
			assertThat(self.statusCode()).as(context).isEqualTo(403);
			assertThat(self.body()).contains("urn:regbridge:problem:maker-checker");
			List<HttpResponse<String>> confirmations = race(
					() -> http.send(post("/api/applicability/" + decisionId + "/confirm", other, null), BodyHandlers.ofString()),
					() -> http.send(post("/api/applicability/" + decisionId + "/confirm", admin, null), BodyHandlers.ofString()));
			assertThat(confirmations).extracting(HttpResponse::statusCode).as(context).containsExactlyInAnyOrder(200, 409);
			assertThat(confirmations).filteredOn(r -> r.statusCode() == 409).singleElement()
					.satisfies(r -> assertThat(r.body()).contains("urn:regbridge:problem:applicability-already-decided"));
			assertThat(auditActors(decisionId)).as(context).hasSize(2);
			assertThat(applicability(requirement, product)).as(context).isEqualTo("not_applicable");

			// 3. Clean up: withdraw, confirmed by someone else -> the cell is back to the seed's state
			HttpResponse<String> withdrawal = http.send(post("/api/applicability/" + decisionId + "/withdraw", proposer,
					"{\"reason\":\"race test clean-up\"}"), BodyHandlers.ofString());
			assertThat(withdrawal.statusCode()).as(context).isEqualTo(201);
			String withdrawalLocation = withdrawal.headers().firstValue("Location").orElseThrow();
			HttpResponse<String> confirmed = http.send(post(withdrawalLocation.substring(withdrawalLocation.indexOf("/api/"))
					+ "/confirm", other, null), BodyHandlers.ofString());
			assertThat(confirmed.statusCode()).as(context).isEqualTo(200);
			assertThat(applicability(requirement, product)).as(context).isEqualTo(before).isEqualTo("assumed");
		}
	}

	/** Runs two requests that start at the same moment; returns their responses in call order. */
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

	private String applicability(Object requirement, Object product) {
		return jdbc.queryForObject("select applicability from coverage_cells(current_date) "
				+ "where requirement_id = ? and product_id = ?", String.class, requirement, product);
	}

	private List<UUID> auditActors(UUID decisionId) {
		return jdbc.queryForList("""
				select actor_id from audit_log where table_name = 'applicability_decision'
				  and row_pk = jsonb_build_object('id', ?::text) order by id""", UUID.class, decisionId.toString());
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
