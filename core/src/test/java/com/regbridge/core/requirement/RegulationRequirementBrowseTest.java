package com.regbridge.core.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.impact.WordDiff;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Filters, sorting and detail content of the regulation and requirement endpoints, on the seed. */
@SpringBootTest
@WithPostgres
@Transactional
class RegulationRequirementBrowseTest {

	private static final PageRequest ALL = PageRequest.of(0, 100);

	@Autowired
	private RegulationService regulations;

	@Autowired
	private RequirementService requirements;

	@Autowired
	private JdbcTemplate jdbc;

	// ---------------- regulations ----------------

	@Test
	void regulationsFilterByDocType() {
		PageResponse<RegulationListItem> page = regulations.list(null, "master_circular", ALL);

		assertThat(page.items()).isNotEmpty()
				.allSatisfy(item -> assertThat(item.docType()).isEqualTo("master_circular"));
		assertThat(page.totalItems())
				.isEqualTo(count("select count(*) from regulation where doc_type = 'master_circular'"));
	}

	@Test
	void regulatorFilterIgnoresCase() {
		assertThat(regulations.list("syn-ira", null, ALL).totalItems()).isEqualTo(count("""
				select count(*) from regulation g join regulator rg on rg.id = g.regulator_id where rg.code = 'SYN-IRA'"""));
	}

	@Test
	void unknownFilterValuesGiveAnEmptyPage() {
		PageResponse<RegulationListItem> page = regulations.list("NO-SUCH-REGULATOR", null, ALL);

		assertThat(page.items()).isEmpty();
		assertThat(page.totalItems()).isZero();
	}

	@Test
	void regulationListShowsTheCurrentRequirementCountAndSyntheticFlag() {
		assertThat(regulations.list(null, null, ALL).items()).allSatisfy(item -> {
			assertThat(item.currentRequirementCount()).isEqualTo(count(
					"select count(*) from requirement where is_current and regulation_id = '" + item.id() + "'"));
			assertThat(item.synthetic()).isTrue();
			assertThat(item.regulatorCode()).isEqualTo("SYN-IRA");
		});
	}

	@Test
	void regulationsCanBeSortedByAnAllowedKey() {
		PageResponse<RegulationListItem> page = regulations.list(null, null,
				PageRequest.of(0, 100, Sort.by(Sort.Order.desc("publishedDate"))));

		assertThat(page.sort()).containsExactly("publishedDate,desc", "id,asc");
		assertThat(page.items()).extracting(RegulationListItem::publishedDate)
				.isSortedAccordingTo(Comparator.nullsLast(Comparator.reverseOrder()));
	}

	@Test
	void regulationDetailListsOldWordingBeforeCurrentAndHasTheRegulator() {
		UUID regulation = jdbc.queryForObject(
				"select regulation_id from requirement where supersedes_id is not null limit 1", UUID.class);

		RegulationDetail detail = regulations.detail(regulation);

		assertThat(detail.regulator().code()).isEqualTo("SYN-IRA");
		assertThat(detail.requirements()).hasSize((int) count(
				"select count(*) from requirement where regulation_id = '" + regulation + "'"));
		List<RegulationDetail.RequirementSummary> chain = detail.requirements().stream()
				.filter(summary -> summary.section().equals("Regulation 11(3)")).toList();
		assertThat(chain).extracting(RegulationDetail.RequirementSummary::current).containsExactly(false, true);
	}

	// ---------------- requirements ----------------

	@Test
	void requirementsAreCurrentOnlyByDefaultAndAllWithCurrentFalse() {
		assertThat(requirements.list(null, true, null, ALL).totalItems())
				.isEqualTo(count("select count(*) from requirement where is_current"));
		assertThat(requirements.list(null, false, null, ALL).totalItems())
				.isEqualTo(count("select count(*) from requirement"));
	}

	@Test
	void requirementsFilterByRegulation() {
		UUID regulation = jdbc.queryForObject("select id from regulation order by citation limit 1", UUID.class);

		PageResponse<RequirementListItem> page = requirements.list(regulation, false, null, ALL);

		assertThat(page.items()).isNotEmpty()
				.allSatisfy(item -> assertThat(item.regulationId()).isEqualTo(regulation));
		assertThat(page.totalItems()).isEqualTo(count(
				"select count(*) from requirement where regulation_id = '" + regulation + "'"));
	}

	@Test
	void requirementsCanBeSortedBySectionDescending() {
		PageResponse<RequirementListItem> page = requirements.list(null, true, null,
				PageRequest.of(0, 100, Sort.by(Sort.Order.desc("section"))));

		assertThat(page.sort()).containsExactly("section,desc", "id,asc");
		// Compare with PostgreSQL's own ordering: its collation may differ from Java's string order.
		assertThat(page.items()).extracting(RequirementListItem::id).containsExactlyElementsOf(jdbc.queryForList(
				"select id from requirement where is_current order by section desc, id", UUID.class));
	}

	@Test
	void versionHistoryIsTheWholeChainOldestFirstFromEitherEnd() {
		UUID current = jdbc.queryForObject(
				"select id from requirement where supersedes_id is not null limit 1", UUID.class);
		UUID older = jdbc.queryForObject("select supersedes_id from requirement where id = ?", UUID.class, current);

		RequirementDetail fromCurrent = requirements.detail(current);
		RequirementDetail fromOlder = requirements.detail(older);

		assertThat(fromCurrent.supersedesId()).isEqualTo(older);
		assertThat(fromCurrent.versions()).extracting(RequirementDetail.Version::id).containsExactly(older, current);
		assertThat(fromCurrent.versions().get(0).current()).isFalse();
		assertThat(fromCurrent.versions().get(0).supersedesId()).isNull();
		assertThat(fromCurrent.versions().get(1).supersedesId()).isEqualTo(older);
		assertThat(fromOlder.versions()).extracting(RequirementDetail.Version::id).containsExactly(older, current);
		assertThat(fromCurrent.versions().get(0).verbatimText())
				.isNotEqualTo(fromCurrent.versions().get(1).verbatimText());

		// each version carries its word diff from the previous one; the first has none
		assertThat(fromCurrent.versions().get(0).changesFromPrevious()).isEmpty();
		List<WordDiff.Segment> changes = fromCurrent.versions().get(1).changesFromPrevious();
		assertThat(changes).extracting(WordDiff.Segment::op).contains(WordDiff.Op.delete, WordDiff.Op.insert);
		String oldText = changes.stream().filter(c -> c.op() != WordDiff.Op.insert).map(WordDiff.Segment::text)
				.collect(Collectors.joining());
		String newText = changes.stream().filter(c -> c.op() != WordDiff.Op.delete).map(WordDiff.Segment::text)
				.collect(Collectors.joining());
		assertThat(oldText).isEqualTo(fromCurrent.versions().get(0).verbatimText());
		assertThat(newText).isEqualTo(fromCurrent.versions().get(1).verbatimText());
		assertThat(fromOlder.versions().get(1).changesFromPrevious()).isEqualTo(changes);
	}

	@Test
	void requirementDetailHasTheFullTextRegulationAndAllItsMappings() {
		UUID requirement = jdbc.queryForObject("""
				select requirement_id from mapping group by requirement_id order by count(*) desc, requirement_id limit 1""",
				UUID.class);

		RequirementDetail detail = requirements.detail(requirement);

		assertThat(detail.verbatimText()).isEqualTo(jdbc.queryForObject(
				"select verbatim_text from requirement where id = ?", String.class, requirement));
		assertThat(detail.regulation().regulatorCode()).isEqualTo("SYN-IRA");
		assertThat(detail.mappings()).hasSize((int) count(
				"select count(*) from mapping where requirement_id = '" + requirement + "'"));
		assertThat(detail.mappings()).allSatisfy(mapping ->
				assertThat(mapping.requirement().section()).isEqualTo(detail.section()));
	}

	@Test
	void unknownIdsAre404() {
		UUID unknown = UUID.randomUUID();

		assertThatThrownBy(() -> regulations.detail(unknown)).isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> requirements.detail(unknown)).isInstanceOf(ResourceNotFoundException.class);
	}

	private long count(String sql) {
		return jdbc.queryForObject(sql, Long.class);
	}
}
