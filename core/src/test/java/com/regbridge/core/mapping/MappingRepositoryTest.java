package com.regbridge.core.mapping;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;

/**
 * Runs the review-queue query against regbridge_dev (synthetic seed: 18 pending,
 * 1 approved, 1 rejected) and counts SQL statements to prove there is no N+1.
 * Needs the dev database and DB_PASSWORD until Testcontainers is added.
 */
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = Replace.NONE)
class MappingRepositoryTest {

	@Autowired
	private MappingRepository mappingRepository;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private Statistics statistics;

	@BeforeEach
	void resetStatistics() {
		statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();
	}

	@Test
	void pendingQueueIsOneStatementAndKeepsRowsWithoutReviewer() {
		List<MappingQueueRow> rows = mappingRepository.findQueueByStatus(MappingStatus.pending);

		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(rows).hasSize(18);
		assertThat(rows).allSatisfy(row -> {
			assertThat(row.status()).isEqualTo(MappingStatus.pending);
			assertThat(row.reviewerName()).isNull();   // LEFT JOIN keeps them
			assertThat(row.reviewedAt()).isNull();
			assertThat(row.regulationCitation()).isNotBlank();
			assertThat(row.verbatimText()).isNotBlank();
			assertThat(row.productCode()).isNotBlank();
			assertThat(row.artifactType()).isNotNull();
		});
		// Seed rows share one created_at, so the tie-breaker decides: highest confidence first.
		assertThat(rows).extracting(MappingQueueRow::confidence)
				.isSortedAccordingTo(Comparator.<BigDecimal>reverseOrder());
	}

	@Test
	void approvedQueueIncludesReviewerInOneStatement() {
		List<MappingQueueRow> rows = mappingRepository.findQueueByStatus(MappingStatus.approved);

		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(rows).singleElement().satisfies(row -> {
			assertThat(row.reviewerName()).isNotBlank();
			assertThat(row.reviewedAt()).isNotNull();
		});
	}

	@Test
	void rejectedQueueIncludesReasonInOneStatement() {
		List<MappingQueueRow> rows = mappingRepository.findQueueByStatus(MappingStatus.rejected);

		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(rows).singleElement().satisfies(row -> {
			assertThat(row.reviewerName()).isNotBlank();
			assertThat(row.reviewedAt()).isNotNull();
			assertThat(row.comment()).isNotBlank();
		});
	}
}
