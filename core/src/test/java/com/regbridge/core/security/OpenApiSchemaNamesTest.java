package com.regbridge.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.regbridge.core.testsupport.TestAuth;
import com.regbridge.core.testsupport.WithPostgres;
import com.regbridge.core.user.UserRole;
import io.swagger.v3.oas.annotations.media.Schema;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * springdoc names a schema after the class's simple name, so two records called Person (or Event, Item, ...) in
 * different DTOs would silently share one schema, and the UI's generated types would describe the wrong one (it
 * happened: MappingHistory.ArtifactRef was described as TrainingExample.ArtifactRef). Such records get an explicit
 * name (@Schema(name = "MappingHistoryArtifactRef")). This test fails if a schema name in the spec belongs to more
 * than one of the app's records, or if a record's schema doesn't list exactly the record's fields.
 */
@SpringBootTest
@AutoConfigureMockMvc
@WithPostgres
class OpenApiSchemaNamesTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private ObjectMapper json;

	@Test
	void everySchemaBelongsToOneRecordAndListsItsFields() throws Exception {
		JsonNode schemas = json.readTree(mvc.perform(get("/v3/api-docs")
						.with(TestAuth.as(UUID.randomUUID(), UserRole.viewer)))
				.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
				.get("components").get("schemas");

		Map<String, List<Class<?>>> recordsByName = new HashMap<>();
		for (Class<?> record : appRecords()) {
			recordsByName.computeIfAbsent(schemaName(record), name -> new ArrayList<>()).add(record);
		}

		List<String> problems = new ArrayList<>();
		int checked = 0;
		for (String name : schemas.propertyNames()) {
			List<Class<?>> records = recordsByName.getOrDefault(name, List.of());
			if (records.size() > 1) {
				problems.add("schema " + name + " is the name of " + records.stream().map(Class::getName).toList()
						+ ": give them @Schema(name = \"<Outer><Inner>\")");
				continue;
			}
			if (records.size() == 1) {
				checked++;
				Set<String> expected = fieldNames(records.getFirst());
				Set<String> actual = new TreeSet<>(schemas.get(name).get("properties").propertyNames());
				if (!expected.equals(actual)) {
					problems.add("schema " + name + " lists " + actual + " but " + records.getFirst().getName() + " has "
							+ expected);
				}
			}
		}
		assertThat(problems).isEmpty();
		assertThat(checked).as("records checked against their schema").isGreaterThan(40);
		assertThat(schemas.has("MappingHistoryArtifactRef")).isTrue();
		assertThat(schemas.has("TrainingExampleArtifactRef")).isTrue();
	}

	/**
	 * Fields whose JSON differs from their Java type: raw JSON (@JsonRawValue String) must be declared as an array
	 * (@ArraySchema) or an object (@Schema(type = "object")) and appear so in the spec, never as a string (the
	 * histories' changes once did, and the UI crashed on the array it got); a field Jackson may leave out
	 * (@JsonInclude(NON_NULL)) must not be required.
	 */
	@Test
	void rawJsonAndOmittableFieldsAreDescribedAsTheyAreSent() throws Exception {
		JsonNode schemas = json.readTree(mvc.perform(get("/v3/api-docs")
						.with(TestAuth.as(UUID.randomUUID(), UserRole.viewer)))
				.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
				.get("components").get("schemas");
		List<String> problems = new ArrayList<>();
		int raw = 0;
		int omittable = 0;
		for (Class<?> record : appRecords()) {
			JsonNode schema = schemas.get(schemaName(record));
			for (var component : record.getRecordComponents()) {
				var accessor = component.getAccessor();
				String where = record.getName() + "." + component.getName();
				if (accessor.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonRawValue.class)) {
					raw++;
					var array = accessor.getAnnotation(io.swagger.v3.oas.annotations.media.ArraySchema.class);
					Schema declared = accessor.getAnnotation(Schema.class);
					String expected = array != null ? "array" : declared != null && "object".equals(declared.type()) ? "object" : null;
					if (expected == null) {
						problems.add(where + " is raw JSON: declare @ArraySchema(...) or @Schema(type = \"object\")");
					}
					else if (schema != null && !schema.get("properties").get(component.getName()).get("type").toString()
							.contains("\"" + expected + "\"")) {
						problems.add(where + " should be " + expected + " in the spec: "
								+ schema.get("properties").get(component.getName()));
					}
				}
				var include = accessor.getAnnotation(com.fasterxml.jackson.annotation.JsonInclude.class);
				if (include != null && include.value() != com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS
						&& schema != null) {
					omittable++;
					JsonNode required = schema.get("required");
					if (required != null && required.toString().contains("\"" + component.getName() + "\"")) {
						problems.add(where + " may be left out of the JSON but is required in the spec");
					}
				}
			}
		}
		assertThat(problems).isEmpty();
		assertThat(raw).as("raw JSON fields seen").isGreaterThanOrEqualTo(6);
		assertThat(omittable).as("omittable fields seen").isGreaterThanOrEqualTo(2);
	}

	@Test
	void theNameRuleItselfWorks() {
		assertThat(schemaName(com.regbridge.core.mapping.MappingHistory.ArtifactRef.class))
				.isEqualTo("MappingHistoryArtifactRef");
		assertThat(schemaName(com.regbridge.core.mapping.MappingQueueItem.class)).isEqualTo("MappingQueueItem");
		assertThat(fieldNames(com.regbridge.core.imports.ImportBatchDetail.Counts.class))
				.containsExactlyInAnyOrder("new", "changed", "unchanged", "retire");
	}

	/** The app's own records (main classes only: test classes have their own small records). */
	static List<Class<?>> appRecords() throws Exception {
		List<Class<?>> records = new ArrayList<>();
		ClassLoader loader = OpenApiSchemaNamesTest.class.getClassLoader();
		for (Resource resource : new PathMatchingResourcePatternResolver(loader)
				.getResources("classpath*:com/regbridge/core/**/*.class")) {
			String url = resource.getURL().toString();
			if (url.contains("/test-classes/")) {
				continue;
			}
			String path = url.substring(url.indexOf("com/regbridge/core/"));
			Class<?> type = Class.forName(path.substring(0, path.length() - ".class".length()).replace('/', '.'), false,
					loader);
			if (type.isRecord()) {
				records.add(type);
			}
		}
		return records;
	}

	static String schemaName(Class<?> type) {
		Schema schema = type.getAnnotation(Schema.class);
		return schema != null && !schema.name().isEmpty() ? schema.name() : type.getSimpleName();
	}

	/** The record's JSON field names (@JsonProperty where a component is renamed, e.g. new_ -> new). */
	static Set<String> fieldNames(Class<?> record) {
		return Arrays.stream(record.getRecordComponents()).map(component -> {
			JsonProperty property = component.getAccessor().getAnnotation(JsonProperty.class);
			return property != null && !property.value().isEmpty() ? property.value() : component.getName();
		}).collect(Collectors.toCollection(TreeSet::new));
	}
}
