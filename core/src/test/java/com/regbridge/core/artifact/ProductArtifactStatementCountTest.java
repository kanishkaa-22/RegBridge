package com.regbridge.core.artifact;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Proves there is no N+1 in the product and artifact endpoints: list pages are 1 or 2 statements,
 * product detail is 2 and artifact detail is 3, for big and small examples alike.
 */
@SpringBootTest
@WithPostgres
@Transactional
class ProductArtifactStatementCountTest {

	@Autowired
	private ProductService products;

	@Autowired
	private ArtifactService artifacts;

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
	void productListIsTwoStatementsForAPartialPageAndOneWhenEverythingFits() {
		Counted<PageResponse<ProductListItem>> partial = counter.count(() -> products.list(PageRequest.of(0, 2)));
		Counted<PageResponse<ProductListItem>> all = counter.count(() -> products.list(PageRequest.of(0, 100)));

		assertThat(partial.statements()).isEqualTo(2);
		assertThat(partial.result().totalItems()).isEqualTo(count("select count(*) from product"));
		assertThat(all.statements()).isEqualTo(1);
	}

	@Test
	void productDetailIsTwoStatementsForEveryProduct() {
		List<UUID> ids = jdbc.queryForList("select id from product order by code", UUID.class);

		assertThat(ids).isNotEmpty().allSatisfy(id ->
				assertThat(counter.count(() -> products.detail(id)).statements()).isEqualTo(2));
	}

	@Test
	void artifactListIsTwoStatementsForAPartialPageAndOneWhenEverythingFits() {
		UUID product = jdbc.queryForObject("select id from product order by code limit 1", UUID.class);

		Counted<PageResponse<ArtifactListItem>> partial =
				counter.count(() -> artifacts.list(null, null, null, PageRequest.of(0, 5)));
		Counted<PageResponse<ArtifactListItem>> filtered = counter.count(() ->
				artifacts.list(product, ArtifactType.guideline, LocalDate.of(2026, 4, 1), PageRequest.of(0, 100)));

		assertThat(partial.statements()).isEqualTo(2);
		assertThat(partial.result().totalItems()).isEqualTo(count("select count(*) from artifact"));
		assertThat(filtered.result().items()).isNotEmpty();
		assertThat(filtered.statements()).isEqualTo(1);

		Counted<PageResponse<ArtifactListItem>> withBody =
				counter.count(() -> artifacts.list(null, null, null, true, PageRequest.of(0, 5)));
		assertThat(withBody.result().items()).allSatisfy(item -> assertThat(item.attributes()).isNotNull());
		assertThat(withBody.statements()).isEqualTo(2);
	}

	@Test
	void artifactDetailIsThreeStatementsWithAndWithoutVersionsAndMappings() {
		UUID rich = jdbc.queryForObject("""
				select a.id from artifact a
				where a.version = 2 and exists (select 1 from mapping m where m.artifact_id = a.id)
				order by a.artifact_code limit 1""", UUID.class);
		UUID plain = jdbc.queryForObject("""
				select a.id from artifact a
				where not exists (select 1 from artifact b where b.product_id = a.product_id and b.type = a.type
				                  and b.artifact_code = a.artifact_code and b.id <> a.id)
				  and not exists (select 1 from mapping m where m.artifact_id = a.id)
				order by a.artifact_code limit 1""", UUID.class);

		Counted<ArtifactDetail> richRun = counter.count(() -> artifacts.detail(rich));
		Counted<ArtifactDetail> plainRun = counter.count(() -> artifacts.detail(plain));

		assertThat(richRun.result().versions()).hasSize(2);
		assertThat(richRun.result().mappings()).isNotEmpty();
		assertThat(plainRun.result().versions()).hasSize(1);
		assertThat(plainRun.result().mappings()).isEmpty();
		assertThat(richRun.statements()).isEqualTo(3);
		assertThat(plainRun.statements()).isEqualTo(3);
	}

	private long count(String sql) {
		return jdbc.queryForObject(sql, Long.class);
	}
}
