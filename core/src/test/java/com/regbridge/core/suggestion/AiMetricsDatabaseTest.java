package com.regbridge.core.suggestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.mapping.CreateMappingRequest;
import com.regbridge.core.mapping.ManualMappingService;
import com.regbridge.core.mapping.MappingDecisionService;
import com.regbridge.core.suggestion.SubmitSuggestionsRequest.Item;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.WithPostgres;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * The AI's track record from real decisions: a run with audit-flagged and ordinary suggestions is submitted by the AI
 * service and decided by a reviewer, a manual mapping is added and approved; the metrics move by exactly that. Every
 * test is ROLLED BACK (the seed has no audit-flagged suggestion, so the test makes its own); counts are live.
 */
@SpringBootTest
@WithPostgres
@Transactional
class AiMetricsDatabaseTest {

	private static final String AUDIT = "audit: random sample for evaluation";
	private static final SubmitSuggestionsRequest.Model MODEL =
			new SubmitSuggestionsRequest.Model("metrics-test", "1.0+test");

	@Autowired
	private AiMetricsService metrics;

	@Autowired
	private SuggestionIntakeService intake;

	@Autowired
	private MappingDecisionService decisions;

	@Autowired
	private ManualMappingService manual;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private UUID aiService;
	private UUID reviewerA;
	private UUID reviewerB;

	@BeforeEach
	void setUp() {
		aiService = userId("ai-service@regbridge.local");
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
	}

	@Test
	void auditPrecisionCountsOnlyDecidedAuditSuggestionsPerModelVersion() {
		AiMetrics before = metrics.metrics();
		assertThat(before.minimumDecisions()).isEqualTo(AiMetrics.MINIMUM_DECISIONS);
		assertThat(before.perModelVersion()).noneMatch(v -> v.model().equals(MODEL.name()));

		List<Map<String, Object>> pairs = freePairs(5);
		List<Item> items = new ArrayList<>();
		for (int i = 0; i < pairs.size(); i++) {
			// four in the audit sample, one ordinary suggestion
			items.add(item(pairs.get(i), i < 4 ? List.of(AUDIT) : null));
		}
		SuggestionRunResult run = intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null, items));
		List<UUID> created = run.items().stream().map(SuggestionRunResult.ItemResult::mappingId).toList();
		decisions.approve(created.get(0), reviewerB, null);
		decisions.approve(created.get(1), reviewerB, null);
		decisions.reject(created.get(2), reviewerB, "Does not comply.");
		// created.get(3) stays pending; the ordinary suggestion is approved but isn't in the audit sample
		decisions.approve(created.get(4), reviewerB, null);

		AiMetrics.ModelVersion version = metrics.metrics().perModelVersion().getFirst();   // newest run first
		assertThat(version.model()).isEqualTo(MODEL.name());
		assertThat(version.modelVersion()).isEqualTo(MODEL.version());
		assertThat(version.synthetic()).isTrue();
		assertThat(version.auditApproved()).isEqualTo(2);
		assertThat(version.auditRejected()).isEqualTo(1);
		assertThat(version.auditPending()).isEqualTo(1);
		// the other versions didn't move
		assertThat(metrics.metrics().perModelVersion().subList(1, before.perModelVersion().size() + 1))
				.isEqualTo(before.perModelVersion());
	}

	@Test
	void missRateComparesApprovedManualWithApprovedAiSuggestedMappingsOnCurrentRequirements() {
		AiMetrics.MissRate before = metrics.metrics().missRate();
		long approvedAi = jdbc.queryForObject("""
				select count(*) from mapping m join requirement q on q.id = m.requirement_id
				where m.status = 'approved' and q.is_current and m.origin = 'ai_suggested'""", Long.class);
		assertThat(before.aiSuggestedApproved()).isEqualTo(approvedAi);

		List<Map<String, Object>> pairs = freePairs(2);
		SuggestionRunResult run = intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null,
				List.of(item(pairs.get(0), null))));
		decisions.approve(run.items().getFirst().mappingId(), reviewerB, null);
		UUID byHand = manual.create(reviewerA, new CreateMappingRequest((UUID) pairs.get(1).get("requirement_id"),
				(UUID) pairs.get(1).get("artifact_id"), "Added by hand: the AI didn't suggest it.")).id();
		AiMetrics.MissRate pending = metrics.metrics().missRate();
		assertThat(pending.manualApproved()).isEqualTo(before.manualApproved());   // pending: not counted yet
		decisions.approve(byHand, reviewerB, null);

		AiMetrics.MissRate after = metrics.metrics().missRate();
		assertThat(after.aiSuggestedApproved()).isEqualTo(before.aiSuggestedApproved() + 1);
		assertThat(after.manualApproved()).isEqualTo(before.manualApproved() + 1);
	}

	@Test
	void medianReviewTimePerModelVersionAndOverallCountsOnlyTimedDecisions() {
		AiMetrics.ReviewTime before = metrics.metrics().reviewTime();
		List<UUID> created = intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null,
				freePairs(5).stream().map(p -> item(p, null)).toList()))
				.items().stream().map(SuggestionRunResult.ItemResult::mappingId).toList();
		decisions.approve(created.get(0), reviewerB, null, 30);
		decisions.reject(created.get(1), reviewerB, "Does not comply.", 90);
		decisions.approve(created.get(2), reviewerB, null, 60);
		decisions.approve(created.get(3), reviewerB, null);          // decided from the queue: not timed
		decisions.approve(created.get(4), reviewerB, null, 7200);    // implausible: not timed

		AiMetrics after = metrics.metrics();
		AiMetrics.ModelVersion version = after.perModelVersion().getFirst();
		assertThat(version.model()).isEqualTo(MODEL.name());
		assertThat(version.reviewTime()).isEqualTo(new AiMetrics.ReviewTime(60.0, 3));
		assertThat(after.reviewTime().timedDecisions()).isEqualTo(before.timedDecisions() + 3);
	}

	@Test
	void twoStatementsWhateverTheData() {
		StatementCounter counter = new StatementCounter(entityManagerFactory);
		Counted<AiMetrics> few = counter.count(() -> metrics.metrics());
		intake.submit(aiService, new SubmitSuggestionsRequest(MODEL, null,
				freePairs(6).stream().map(p -> item(p, List.of(AUDIT))).toList()));
		Counted<AiMetrics> more = counter.count(() -> metrics.metrics());
		assertThat(few.statements()).isEqualTo(2);
		assertThat(more.statements()).isEqualTo(2);
	}

	private static Item item(Map<String, Object> pair, List<String> flags) {
		return new Item((UUID) pair.get("requirement_id"), (UUID) pair.get("artifact_id"), new BigDecimal("0.6"),
				"[FICTITIOUS] metrics test rationale", flags);
	}

	private List<Map<String, Object>> freePairs(int n) {
		return jdbc.queryForList("""
				select r.id as requirement_id, a.id as artifact_id
				from requirement r join artifact a on a.is_synthetic
				where r.is_current and r.is_synthetic
				  and (a.expiration_date is null or a.expiration_date > current_date)
				  and a.effective_date <= current_date
				  and not exists (select 1 from mapping m where m.requirement_id = r.id and m.artifact_id = a.id)
				  and not exists (select 1 from applicability_decision d where d.requirement_id = r.id
				                  and d.product_id = a.product_id and d.kind = 'not_applicable')
				order by r.section, a.artifact_code, a.version limit ?""", n);
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
