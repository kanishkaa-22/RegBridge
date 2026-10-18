package com.regbridge.core.mapping;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.WithPostgres;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * The paged review queue against the seeded test container. Proves there is no N+1: a page is
 * 1 SQL statement when it shows the total, 2 (data + count) otherwise. Sizes are live counts.
 */
@SpringBootTest
@WithPostgres
@Transactional
class MappingQueueQueriesTest {

	@Autowired
	private MappingQueueService service;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private StatementCounter counter;

	@BeforeEach
	void setUp() {
		counter = new StatementCounter(entityManagerFactory);
	}

	@Test
	void pendingQueueThatFitsOnOnePageIsOneStatementAndKeepsRowsWithoutReviewer() {
		Counted<PageResponse<MappingQueueItem>> run =
				counter.count(() -> service.listByStatus(MappingStatus.pending, PageRequest.of(0, 100)));

		assertThat(run.statements()).isEqualTo(1);
		PageResponse<MappingQueueItem> page = run.result();
		assertThat(page.items()).isNotEmpty().hasSize(liveCount(MappingStatus.pending));
		assertThat(page.totalItems()).isEqualTo(liveCount(MappingStatus.pending));
		assertThat(page.items()).allSatisfy(item -> {
			assertThat(item.status()).isEqualTo(MappingStatus.pending);
			assertThat(item.reviewerName()).isNull();   // LEFT JOIN keeps them
			assertThat(item.reviewedAt()).isNull();
			assertThat(item.requirement().regulationCitation()).isNotBlank();
			assertThat(item.requirement().verbatimText()).isNotBlank();
			assertThat(item.artifact().productCode()).isNotBlank();
			assertThat(item.synthetic()).isTrue();
			Map<String, Object> pair = jdbc.queryForMap(
					"select requirement_id, artifact_id, created_by from mapping where id = ?", item.id());
			assertThat(item.requirement().id()).isEqualTo(pair.get("requirement_id"));
			assertThat(item.artifact().id()).isEqualTo(pair.get("artifact_id"));
			assertThat(item.createdById()).isEqualTo(pair.get("created_by"));
		});
		// Seed rows share one created_at, so the tie-breaker decides: highest confidence first.
		assertThat(page.items()).extracting(MappingQueueItem::confidence)
				.isSortedAccordingTo(Comparator.<BigDecimal>reverseOrder());
	}

	@Test
	void uncertaintySortPutsTheClosestToACoinTossFirst() {
		PageResponse<MappingQueueItem> page = service.listByStatus(MappingStatus.pending,
				PageRequest.of(0, 100, Sort.by(Sort.Order.desc("uncertainty"))));

		assertThat(page.sort()).containsExactly("uncertainty,desc", "id,asc");
		List<BigDecimal> withConfidence = page.items().stream().map(MappingQueueItem::confidence)
				.takeWhile(java.util.Objects::nonNull).toList();
		assertThat(withConfidence).isNotEmpty()
				.extracting(c -> new BigDecimal("0.5").subtract(c.subtract(new BigDecimal("0.5")).abs()))
				.isSortedAccordingTo(Comparator.<BigDecimal>reverseOrder());
		// rows without a confidence (manual mappings) come last
		assertThat(page.items().subList(withConfidence.size(), page.items().size()))
				.allSatisfy(item -> assertThat(item.confidence()).isNull());
	}

	@Test
	void smallPageIsTwoStatementsDataPlusCount() {
		Counted<PageResponse<MappingQueueItem>> run =
				counter.count(() -> service.listByStatus(MappingStatus.pending, PageRequest.of(1, 5)));

		assertThat(run.statements()).isEqualTo(2);
		assertThat(run.result().items()).hasSize(5);
		assertThat(run.result().page()).isEqualTo(1);
		assertThat(run.result().totalItems()).isEqualTo(liveCount(MappingStatus.pending));
		assertThat(run.result().hasNext()).isTrue();
	}

	@Test
	void pagesDontOverlapAndCoverEveryRow() {
		int total = liveCount(MappingStatus.pending);
		Set<UUID> seen = new HashSet<>();
		for (int page = 0; page * 5 < total; page++) {
			service.listByStatus(MappingStatus.pending, PageRequest.of(page, 5)).items()
					.forEach(item -> assertThat(seen.add(item.id())).as("duplicate %s", item.id()).isTrue());
		}
		assertThat(seen).hasSize(total);
	}

	@Test
	void decidedQueuesIncludeReviewerAndReason() {
		assertThat(service.listByStatus(MappingStatus.approved, PageRequest.of(0, 100)).items())
				.isNotEmpty()
				.hasSize(liveCount(MappingStatus.approved))
				.allSatisfy(item -> {
					assertThat(item.reviewerName()).isNotBlank();
					assertThat(item.reviewedAt()).isNotNull();
				});
		assertThat(service.listByStatus(MappingStatus.rejected, PageRequest.of(0, 100)).items())
				.isNotEmpty()
				.hasSize(liveCount(MappingStatus.rejected))
				.allSatisfy(item -> assertThat(item.comment()).isNotBlank());
	}

	@Test
	void mappingsOfOneRequirementAreOneStatement() {
		UUID requirement = jdbc.queryForObject(
				"select requirement_id from mapping group by requirement_id order by count(*) desc, requirement_id limit 1",
				UUID.class);
		int expected = jdbc.queryForObject("select count(*) from mapping where requirement_id = ?", Integer.class,
				requirement);

		Counted<?> run = counter.count(() -> service.listForRequirement(requirement));

		assertThat(run.statements()).isEqualTo(1);
		assertThat((List<?>) run.result()).hasSize(expected);
	}

	private int liveCount(MappingStatus status) {
		return jdbc.queryForObject("select count(*) from mapping where status = ?::mapping_status", Integer.class,
				status.name());
	}
}
