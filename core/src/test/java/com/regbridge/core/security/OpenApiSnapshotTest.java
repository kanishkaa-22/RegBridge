package com.regbridge.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.regbridge.core.testsupport.TestAuth;
import com.regbridge.core.testsupport.WithPostgres;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/**
 * The UI's API types are generated from ui/openapi.json, a committed copy of GET /v3/api-docs. This test fails when
 * the copy is stale (an endpoint or DTO changed without regenerating it). To update it after an API change:
 * <pre>
 * .\mvnw.cmd test -Dtest=OpenApiSnapshotTest "-Dregbridge.openapi.write=true"
 * </pre>
 * then in ui/: npm run gen (the TypeScript types), and commit both.
 */
@SpringBootTest
@AutoConfigureMockMvc
@WithPostgres
class OpenApiSnapshotTest {

	static final Path SNAPSHOT = Path.of("..", "ui", "openapi.json");

	@Autowired
	private MockMvc mvc;

	@Autowired
	private ObjectMapper json;

	@Test
	void theCommittedSpecIsCurrent() throws Exception {
		String body = mvc.perform(get("/v3/api-docs").with(TestAuth.as(UUID.randomUUID(), UserRole.viewer)))
				.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
		JsonNode spec = json.readTree(body);
		String current = json.writer().with(SerializationFeature.INDENT_OUTPUT).writeValueAsString(spec)
				.replace("\r\n", "\n") + "\n";

		// the logged-in user is never a parameter (springdoc must ignore @AuthenticationPrincipal)
		spec.get("paths").properties().forEach(path -> path.getValue().properties().forEach(operation -> {
			JsonNode parameters = operation.getValue().get("parameters");
			if (parameters != null) {
				parameters.forEach(parameter -> assertThat(parameter.get("name").asString())
						.as(operation.getKey() + " " + path.getKey()).isNotIn("apiKeyId", "mustChangePassword", "synthetic"));
			}
		}));
		Set<String> operationIds = new HashSet<>();
		spec.get("paths").properties().forEach(path -> path.getValue().properties().forEach(operation ->
				assertThat(operationIds.add(operation.getValue().get("operationId").asString()))
						.as("operationId of " + operation.getKey() + " " + path.getKey() + " is unique").isTrue()));

		if (Boolean.getBoolean("regbridge.openapi.write")) {
			Files.writeString(SNAPSHOT, current, StandardCharsets.UTF_8);
			return;
		}
		assertThat(SNAPSHOT).as("ui/openapi.json missing: run this test with -Dregbridge.openapi.write=true").exists();
		String committed = Files.readString(SNAPSHOT, StandardCharsets.UTF_8).replace("\r\n", "\n");
		assertThat(committed).as("ui/openapi.json is stale: run .\\mvnw.cmd test -Dtest=OpenApiSnapshotTest "
				+ "\"-Dregbridge.openapi.write=true\", then npm run gen in ui/").isEqualTo(current);
	}
}
