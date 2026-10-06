package com.regbridge.core.requirement;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keyword search on the seeded requirement text (websearch_to_tsquery + ts_rank_cd).
 * Expected totals come from the same predicate run directly in SQL (live counts).
 */
@SpringBootTest
@WithPostgres
@Transactional
class RequirementSearchTest {

	@Autowired
	private RequirementService service;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void wordsCloseTogetherRankHigher() {
		List<RequirementListItem> items = search("claim survey", true).items();

		assertThat(items).extracting(RequirementListItem::section)
				.containsExactly("Regulation 14(5)", "Regulation 14(2)");
		assertThat(items).extracting(RequirementListItem::rank)
				.doesNotContainNull()
				.isSortedAccordingTo(Comparator.reverseOrder());
	}

	@Test
	void englishStemmingMatchesOtherWordForms() {
		assertThat(search("surveyors", true).items()).extracting(RequirementListItem::section)
				.contains("Regulation 14(2)");   // its text says "surveyor"
	}

	@Test
	void minusExcludesAWord() {
		List<RequirementListItem> items = search("claim -survey", true).items();

		assertThat(items).isNotEmpty();
		assertThat(items).extracting(RequirementListItem::section)
				.doesNotContain("Regulation 14(2)", "Regulation 14(5)");
		assertThat(items).allSatisfy(item -> assertThat(item.verbatimText()).containsIgnoringCase("claim"));
	}

	@Test
	void quotesSearchForAPhrase() {
		List<RequirementListItem> items = search("\"free-look period\"", true).items();

		assertThat(items).isNotEmpty()
				.allSatisfy(item -> assertThat(item.verbatimText()).containsIgnoringCase("free-look period"));
	}

	@Test
	void onlyStopWordsGivesAnEmptyPageNotAnError() {
		PageResponse<RequirementListItem> page = search("the", true);

		assertThat(page.items()).isEmpty();
		assertThat(page.totalItems()).isZero();
	}

	@Test
	void currentOnlyByDefaultAndSupersededWordingWithCurrentFalse() {
		PageResponse<RequirementListItem> current = search("grievance", true);
		PageResponse<RequirementListItem> all = search("grievance", false);

		assertThat(current.items()).allSatisfy(item -> assertThat(item.current()).isTrue());
		assertThat(all.items()).anySatisfy(item -> assertThat(item.current()).isFalse());
		assertThat(current.totalItems()).isEqualTo(liveMatches("grievance", true));
		assertThat(all.totalItems()).isEqualTo(liveMatches("grievance", false));
	}

	@Test
	void searchCanBeLimitedToOneRegulation() {
		UUID regulation = jdbc.queryForObject("""
				select r.regulation_id from requirement r, websearch_to_tsquery('english', 'claim') q
				where r.search_tsv @@ q group by r.regulation_id order by count(*), r.regulation_id limit 1""",
				UUID.class);

		PageResponse<RequirementListItem> page = service.list(regulation, true, "claim", PageRequest.of(0, 100));

		assertThat(page.items()).isNotEmpty()
				.allSatisfy(item -> assertThat(item.regulationId()).isEqualTo(regulation));
	}

	@Test
	void verbatimTextComesBackExactlyAsStored() {
		RequirementListItem item = search("surveyors", true).items().getFirst();

		assertThat(item.verbatimText()).isEqualTo(jdbc.queryForObject(
				"select verbatim_text from requirement where id = ?", String.class, item.id()));
	}

	@Test
	void plainListHasNoRank() {
		assertThat(service.list(null, true, null, PageRequest.of(0, 100)).items())
				.allSatisfy(item -> assertThat(item.rank()).isNull());
	}

	private PageResponse<RequirementListItem> search(String q, boolean currentOnly) {
		return service.list(null, currentOnly, q, PageRequest.of(0, 100));
	}

	private long liveMatches(String q, boolean currentOnly) {
		return jdbc.queryForObject("""
				select count(*) from requirement r, websearch_to_tsquery('english', ?) q
				where r.search_tsv @@ q and (r.is_current or not ?)""", Long.class, q, currentOnly);
	}
}
