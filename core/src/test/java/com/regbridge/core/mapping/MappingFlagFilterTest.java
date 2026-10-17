package com.regbridge.core.mapping;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.suggestion.SubmitSuggestionsRequest;
import com.regbridge.core.suggestion.SubmitSuggestionsRequest.Item;
import com.regbridge.core.suggestion.SuggestionIntakeService;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.WithPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * GET /api/mappings?flag=: only mappings with a flag starting with the given text (e.g. the AI's audit sample),
 * matched literally (LIKE wildcards in the filter are escaped), still 1 or 2 statements. Every test is ROLLED BACK;
 * counts are live.
 */
@SpringBootTest
@WithPostgres
@Transactional
class MappingFlagFilterTest {

	private static final String AUDIT = "audit: random sample for evaluation";
	private static final PageRequest ALL = PageRequest.of(0, 100);

	@Autowired
	private MappingQueueService service;

	@Autowired
	private SuggestionIntakeService intake;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private UUID aiService;

	@BeforeEach
	void setUp() {
		aiService = jdbc.queryForObject("select id from app_user where email = 'ai-service@regbridge.local'", UUID.class);
	}

	@Test
	void auditFilterReturnsExactlyTheAuditSample() {
		List<Map<String, Object>> pairs = freePairs(5);
		List<Item> items = new ArrayList<>();
		for (int i = 0; i < pairs.size(); i++) {
			items.add(new Item((UUID) pairs.get(i).get("requirement_id"), (UUID) pairs.get(i).get("artifact_id"),
					new BigDecimal("0.5"), "[FICTITIOUS] test rationale",
					i < 2 ? List.of(AUDIT, "number_mismatch: 15 days vs 14 days") : i == 2 ? List.of("low_confidence") : null));
		}
		intake.submit(aiService, new SubmitSuggestionsRequest(new SubmitSuggestionsRequest.Model("test", "1"), null, items));

		PageResponse<MappingQueueItem> audit = service.listByStatus(MappingStatus.pending, "audit", ALL);

		assertThat(audit.totalItems()).isEqualTo(liveCount("pending", "audit%")).isEqualTo(2);
		assertThat(audit.items()).allSatisfy(item -> assertThat(item.flags()).anyMatch(f -> f.startsWith("audit")));
		// a flag later in the list counts too, and the filter is a prefix of the flag text
		assertThat(service.listByStatus(MappingStatus.pending, "number_mismatch: 15", ALL).totalItems())
				.isEqualTo(liveCount("pending", "number!_mismatch: 15%"));
		assertThat(service.listByStatus(MappingStatus.pending, "  audit  ", ALL).totalItems()).isEqualTo(2);   // trimmed
		assertThat(service.listByStatus(MappingStatus.pending, "random", ALL).totalItems()).isZero();   // prefix only
	}

	@Test
	void likeWildcardsInTheFilterAreMatchedLiterally() {
		// the seed has "number_mismatch: 15 days vs 14 days" on a pending suggestion
		assertThat(service.listByStatus(MappingStatus.pending, "number_mismatch", ALL).totalItems()).isPositive();
		assertThat(service.listByStatus(MappingStatus.pending, "numberXmismatch", ALL).totalItems()).isZero();   // _ literal
		assertThat(service.listByStatus(MappingStatus.pending, "%", ALL).totalItems()).isZero();               // % literal
		assertThat(service.listByStatus(MappingStatus.pending, "number%", ALL).totalItems()).isZero();
		assertThat(service.listByStatus(MappingStatus.pending, "!", ALL).totalItems()).isZero();               // escape char
	}

	@Test
	void theFilterCombinesWithStatus() {
		// the seed's rejected suggestion carries "possible_exclusion: ..."; no pending one does
		assertThat(service.listByStatus(MappingStatus.rejected, "possible_exclusion", ALL).totalItems())
				.isEqualTo(liveCount("rejected", "possible!_exclusion%")).isPositive();
		assertThat(service.listByStatus(MappingStatus.pending, "possible_exclusion", ALL).totalItems())
				.isEqualTo(liveCount("pending", "possible!_exclusion%"));
	}

	@Test
	void aFilteredPageIsStillOneOrTwoStatements() {
		StatementCounter counter = new StatementCounter(entityManagerFactory);
		entityManager.flush();
		entityManager.clear();
		Counted<PageResponse<MappingQueueItem>> fits = counter.count(() ->
				service.listByStatus(MappingStatus.pending, "number_mismatch", ALL));
		Counted<PageResponse<MappingQueueItem>> partial = counter.count(() ->
				service.listByStatus(MappingStatus.pending, "low_confidence", PageRequest.of(1, 1)));

		assertThat(fits.statements()).isEqualTo(1);
		assertThat(partial.statements()).isEqualTo(2);    // a page that doesn't show the total: data + count
	}

	@Test
	void likePrefixEscapesItsWildcards() {
		assertThat(MappingQueries.likePrefix("audit")).isEqualTo("audit%");
		assertThat(MappingQueries.likePrefix("50%_off!")).isEqualTo("50!%!_off!!%");
	}

	private long liveCount(String status, String likePattern) {
		return jdbc.queryForObject("""
				select count(*) from mapping m where m.status = cast(? as mapping_status)
				and exists (select 1 from unnest(m.flags) f where f like ? escape '!')""", Long.class, status, likePattern);
	}

	private List<Map<String, Object>> freePairs(int n) {
		return jdbc.queryForList("""
				select r.id as requirement_id, a.id as artifact_id
				from requirement r join artifact a on a.is_synthetic
				where r.is_current and r.is_synthetic
				  and (a.expiration_date is null or a.expiration_date > current_date)
				  and not exists (select 1 from mapping m where m.requirement_id = r.id and m.artifact_id = a.id)
				  and not exists (select 1 from applicability_decision d where d.requirement_id = r.id
				                  and d.product_id = a.product_id and d.kind = 'not_applicable')
				order by r.section, a.artifact_code, a.version limit ?""", n);
	}
}
