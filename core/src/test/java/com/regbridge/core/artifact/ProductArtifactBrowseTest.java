package com.regbridge.core.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Filters, sorting and detail content of the product and artifact endpoints, on the seed. */
@SpringBootTest
@WithPostgres
@Transactional
class ProductArtifactBrowseTest {

	private static final PageRequest ALL = PageRequest.of(0, 100);
	/** Seed: some wordings and rate tables were revised from the start of FY 2026-27. */
	private static final LocalDate DAY_BEFORE_REVISION = LocalDate.of(2026, 3, 31);
	private static final LocalDate REVISION_DAY = LocalDate.of(2026, 4, 1);

	@Autowired
	private ProductService products;

	@Autowired
	private ArtifactService artifacts;

	@Autowired
	private JdbcTemplate jdbc;

	// ---------------- products ----------------

	@Test
	void productDetailCountsMatchTheDatabase() {
		UUID product = jdbc.queryForObject("select id from product order by code limit 1", UUID.class);

		ProductDetail detail = products.detail(product);

		assertThat(detail.inForcePolicyCount()).isEqualTo(count(
				"select count(*) from in_force_policy where status = 'in_force' and product_id = '" + product + "'"));
		assertThat(detail.artifactCounts()).containsOnlyKeys(ArtifactType.values());
		for (ArtifactType type : ArtifactType.values()) {
			assertThat(detail.artifactCounts().get(type)).as(type.name()).isEqualTo(count(
					"select count(*) from artifact where type = '" + type + "' and product_id = '" + product + "'"));
		}
		assertThat(detail.synthetic()).isTrue();
		assertThat(detail.jurisdiction()).isEqualTo("IN");
	}

	@Test
	void productsAreSortedByCodeByDefault() {
		PageResponse<ProductListItem> page = products.list(ALL);

		assertThat(page.sort()).containsExactly("code,asc", "id,asc");
		assertThat(page.items()).extracting(ProductListItem::id)
				.containsExactlyElementsOf(jdbc.queryForList("select id from product order by code, id", UUID.class));
	}

	// ---------------- artifact filters ----------------

	@Test
	void inForceOnMatchesTheDatabaseValidityRangeOnBothSidesOfTheRevision() {
		for (LocalDate day : List.of(DAY_BEFORE_REVISION, REVISION_DAY)) {
			PageResponse<ArtifactListItem> page = artifacts.list(null, null, day, ALL);

			// The database's own generated column validity = [effective, expiration) is the oracle.
			assertThat(page.items()).as(day.toString()).extracting(ArtifactListItem::id)
					.containsExactlyInAnyOrderElementsOf(jdbc.queryForList(
							"select id from artifact where validity @> ?::date", UUID.class, day.toString()));
			// At most one version of each code is in force on any day.
			assertThat(page.items().stream()
					.collect(Collectors.groupingBy(item -> item.productCode() + "/" + item.type() + "/" + item.code(),
							Collectors.counting())).values())
					.as(day.toString()).allSatisfy(n -> assertThat(n).isEqualTo(1L));
		}
	}

	@Test
	void revisedCodeSwitchesFromVersion1ToVersion2OnTheRevisionDay() {
		Map<String, Object> revised = jdbc.queryForMap("""
				select a.product_id, a.artifact_code from artifact a
				where a.version = 2 and a.effective_date = date '2026-04-01' order by a.artifact_code limit 1""");
		UUID product = (UUID) revised.get("product_id");
		String code = (String) revised.get("artifact_code");

		assertThat(versionInForce(product, code, DAY_BEFORE_REVISION)).isEqualTo(1);   // v1 expires 2026-04-01 (exclusive)
		assertThat(versionInForce(product, code, REVISION_DAY)).isEqualTo(2);          // v2 starts 2026-04-01 (inclusive)
	}

	@Test
	void artifactsFilterByProductAndType() {
		UUID product = jdbc.queryForObject("select id from product order by code limit 1", UUID.class);

		PageResponse<ArtifactListItem> page = artifacts.list(product, ArtifactType.rate, null, ALL);

		assertThat(page.items()).isNotEmpty().allSatisfy(item -> {
			assertThat(item.productId()).isEqualTo(product);
			assertThat(item.type()).isEqualTo(ArtifactType.rate);
			assertThat(item.synthetic()).isTrue();
		});
		assertThat(page.totalItems()).isEqualTo(count(
				"select count(*) from artifact where type = 'rate' and product_id = '" + product + "'"));
	}

	@Test
	void artifactsCanBeSortedByEffectiveDateDescending() {
		PageResponse<ArtifactListItem> page = artifacts.list(null, null, null,
				PageRequest.of(0, 100, Sort.by(Sort.Order.desc("effectiveDate"))));

		assertThat(page.sort()).containsExactly("effectiveDate,desc", "id,asc");
		assertThat(page.items()).extracting(ArtifactListItem::id).containsExactlyElementsOf(jdbc.queryForList(
				"select id from artifact order by effective_date desc, id limit 100", UUID.class));
	}

	@Test
	void includeBodyGivesEveryRowItsBodyAndAttributesAsStored() {
		List<ArtifactListItem> items = artifacts.list(null, null, null, true, ALL).items();

		assertThat(items).isNotEmpty().allSatisfy(item -> {
			Map<String, Object> db = jdbc.queryForMap("select body, attributes::text as attributes from artifact where id = ?", item.id());
			assertThat(item.body()).isEqualTo(db.get("body"));
			assertThat(item.attributes()).isEqualTo(db.get("attributes"));
		});
		assertThat(artifacts.list(null, null, null, ALL).items())
				.allSatisfy(item -> assertThat(item.body()).isNull());
	}

	// ---------------- artifact detail ----------------

	@Test
	void attributesComeBackAsTheExactJsonTheDatabaseHolds() throws Exception {
		UUID rate = jdbc.queryForObject(
				"select id from artifact where type = 'rate' and version = 2 order by artifact_code limit 1", UUID.class);

		ArtifactDetail detail = artifacts.detail(rate);

		String inDatabase = jdbc.queryForObject("select attributes::text from artifact where id = ?", String.class, rate);
		assertThat(detail.attributes()).isEqualTo(inDatabase);
		assertThat(JsonMapper.builder().build().readTree(detail.attributes()).isObject()).isTrue();
		assertThat(detail.body()).isEqualTo(jdbc.queryForObject("select body from artifact where id = ?", String.class, rate));
	}

	@Test
	void detailListsEveryVersionOfTheCodeOldestFirstFromEitherVersion() {
		Map<String, Object> revised = jdbc.queryForMap("""
				select a.id, a.product_id, a.type::text as type, a.artifact_code from artifact a
				where a.version = 2 order by a.artifact_code limit 1""");
		UUID v2 = (UUID) revised.get("id");
		List<UUID> expected = jdbc.queryForList(
				"select id from artifact where product_id = ? and type = ?::artifact_type and artifact_code = ? order by version",
				UUID.class, revised.get("product_id"), revised.get("type"), revised.get("artifact_code"));
		UUID v1 = expected.getFirst();

		assertThat(artifacts.detail(v2).versions()).extracting(ArtifactDetail.Version::id).containsExactlyElementsOf(expected);
		assertThat(artifacts.detail(v1).versions()).extracting(ArtifactDetail.Version::id).containsExactlyElementsOf(expected);
		assertThat(artifacts.detail(v2).versions()).extracting(ArtifactDetail.Version::version).containsExactly(1, 2);
	}

	@Test
	void detailMappingsAreThoseOfThisVersion() {
		UUID artifact = jdbc.queryForObject(
				"select artifact_id from mapping group by artifact_id order by count(*) desc, artifact_id limit 1", UUID.class);

		ArtifactDetail detail = artifacts.detail(artifact);

		assertThat(detail.mappings()).hasSize((int) count(
				"select count(*) from mapping where artifact_id = '" + artifact + "'"));
		assertThat(detail.mappings()).allSatisfy(mapping -> {
			assertThat(mapping.artifact().code()).isEqualTo(detail.code());
			assertThat(mapping.artifact().version()).isEqualTo(detail.version());
		});
	}

	@Test
	void unknownIdsAre404() {
		UUID unknown = UUID.randomUUID();

		assertThatThrownBy(() -> products.detail(unknown)).isInstanceOf(ResourceNotFoundException.class)
				.hasMessage("No product with id " + unknown + ".");
		assertThatThrownBy(() -> artifacts.detail(unknown)).isInstanceOf(ResourceNotFoundException.class)
				.hasMessage("No artifact with id " + unknown + ".");
	}

	private int versionInForce(UUID product, String code, LocalDate day) {
		List<ArtifactListItem> items = artifacts.list(product, null, day, ALL).items().stream()
				.filter(item -> item.code().equals(code)).toList();
		assertThat(items).as("%s on %s", code, day).hasSize(1);
		return items.getFirst().version();
	}

	private long count(String sql) {
		return jdbc.queryForObject(sql, Long.class);
	}
}
