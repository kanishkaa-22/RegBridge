package com.regbridge.core.requirement;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Proves there is no N+1 in the regulation and requirement browse endpoints: every list page
 * is 1 statement when it shows the total and 2 (data + count) otherwise, and every detail needs
 * the same number of statements for a big and a small example.
 */
@SpringBootTest
@WithPostgres
@Transactional
class BrowseStatementCountTest {

	@Autowired
	private RegulationService regulations;

	@Autowired
	private RequirementService requirements;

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
	void regulationListIsTwoStatementsForAPartialPageAndOneWhenEverythingFits() {
		long total = count("select count(*) from regulation");

		Counted<PageResponse<RegulationListItem>> partial =
				counter.count(() -> regulations.list(null, null, PageRequest.of(0, 2)));
		Counted<PageResponse<RegulationListItem>> all =
				counter.count(() -> regulations.list(null, null, PageRequest.of(0, 100)));

		assertThat(partial.statements()).isEqualTo(2);
		assertThat(partial.result().totalItems()).isEqualTo(total);
		assertThat(all.statements()).isEqualTo(1);
		assertThat(all.result().items()).hasSize((int) total);
	}

	@Test
	void regulationDetailIsTwoStatementsForTheBiggestAndTheSmallestRegulation() {
		UUID biggest = regulationWithRequirements("desc");
		UUID smallest = regulationWithRequirements("asc");

		Counted<RegulationDetail> big = counter.count(() -> regulations.detail(biggest));
		Counted<RegulationDetail> small = counter.count(() -> regulations.detail(smallest));

		assertThat(big.result().requirements()).hasSizeGreaterThan(small.result().requirements().size());
		assertThat(big.statements()).isEqualTo(2);
		assertThat(small.statements()).isEqualTo(2);
	}

	@Test
	void requirementListIsTwoStatementsForAPartialPageAndOneWhenEverythingFits() {
		Counted<PageResponse<RequirementListItem>> partial =
				counter.count(() -> requirements.list(null, true, null, PageRequest.of(0, 3)));
		Counted<PageResponse<RequirementListItem>> all =
				counter.count(() -> requirements.list(null, true, null, PageRequest.of(0, 100)));

		assertThat(partial.statements()).isEqualTo(2);
		assertThat(partial.result().totalItems()).isEqualTo(count("select count(*) from requirement where is_current"));
		assertThat(all.statements()).isEqualTo(1);
	}

	@Test
	void searchIsTwoStatementsForAPartialPageAndOneWhenEverythingFits() {
		Counted<PageResponse<RequirementListItem>> partial =
				counter.count(() -> requirements.list(null, true, "grievance", PageRequest.of(0, 1)));
		Counted<PageResponse<RequirementListItem>> all =
				counter.count(() -> requirements.list(null, true, "grievance", PageRequest.of(0, 100)));

		assertThat(partial.result().totalItems()).isGreaterThan(1);
		assertThat(partial.statements()).isEqualTo(2);
		assertThat(all.statements()).isEqualTo(1);
	}

	@Test
	void requirementDetailIsThreeStatementsWithAndWithoutVersionHistory() {
		UUID withHistory = jdbc.queryForObject(
				"select id from requirement where supersedes_id is not null order by id limit 1", UUID.class);
		UUID withoutHistory = jdbc.queryForObject("""
				select r.id from requirement r
				where r.supersedes_id is null and not exists (select 1 from requirement n where n.supersedes_id = r.id)
				order by r.id limit 1""", UUID.class);

		Counted<RequirementDetail> chained = counter.count(() -> requirements.detail(withHistory));
		Counted<RequirementDetail> single = counter.count(() -> requirements.detail(withoutHistory));

		assertThat(chained.result().versions()).hasSize(2);
		assertThat(single.result().versions()).hasSize(1);
		assertThat(chained.statements()).isEqualTo(3);
		assertThat(single.statements()).isEqualTo(3);
	}

	@Test
	void requirementDetailStatementsDontGrowWithItsMappings() {
		UUID mostMappings = jdbc.queryForObject("""
				select r.id from requirement r left join mapping m on m.requirement_id = r.id
				group by r.id order by count(m.id) desc, r.id limit 1""", UUID.class);
		// Our own requirement without mappings (rolled back): the seed may map every one of its requirements.
		UUID noMappings = jdbc.queryForObject("""
				insert into requirement (regulation_id, section, verbatim_text, source, url, retrieval_date, is_synthetic)
				select regulation_id, 'Test 99(9)', 'Test wording without mappings.', source, url, now(), true
				from requirement where is_synthetic order by id limit 1
				returning id""", UUID.class);

		Counted<RequirementDetail> many = counter.count(() -> requirements.detail(mostMappings));
		Counted<RequirementDetail> none = counter.count(() -> requirements.detail(noMappings));

		assertThat(many.result().mappings()).hasSizeGreaterThan(1);
		assertThat(none.result().mappings()).isEmpty();
		assertThat(many.statements()).isEqualTo(none.statements()).isEqualTo(3);
	}

	private UUID regulationWithRequirements(String direction) {
		return jdbc.queryForObject("""
				select g.id from regulation g left join requirement r on r.regulation_id = g.id
				group by g.id order by count(r.id) %s, g.id limit 1""".formatted(direction), UUID.class);
	}

	private long count(String sql) {
		return jdbc.queryForObject(sql, Long.class);
	}
}
