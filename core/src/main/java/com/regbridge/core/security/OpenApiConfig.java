package com.regbridge.core.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * The API description (springdoc): generated on demand from the controllers at GET /v3/api-docs, Swagger UI at
 * /swagger-ui.html; both for logged-in people only (AccessRules). Each operation's description ends with the
 * callers AccessRules allows, so the docs can't drift from the rules.
 */
@Configuration
public class OpenApiConfig {

	static final String SESSION = "session";
	static final String CSRF = "csrf";
	static final String API_KEY = "apiKey";

	@Bean
	OpenAPI regbridgeOpenApi() {
		return new OpenAPI()
				.info(new Info().title("RegBridge API").version("v1").description("""
						Compliance mapping for Indian general insurance (IRDAI). People log in with POST \
						/api/auth/login (session cookie REGBRIDGE_SESSION) and send the XSRF-TOKEN cookie's value in \
						the X-XSRF-TOKEN header on every POST; service accounts send X-API-Key. Errors are Problem \
						Details (RFC 9457) with type urn:regbridge:problem:<name>. Each operation lists who may call it."""))
				.components(new Components()
						.addSecuritySchemes(SESSION, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
								.in(SecurityScheme.In.COOKIE).name(SecurityConfig.SESSION_COOKIE)
								.description("Set by POST /api/auth/login (HttpOnly)."))
						.addSecuritySchemes(CSRF, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
								.in(SecurityScheme.In.HEADER).name("X-XSRF-TOKEN")
								.description("The XSRF-TOKEN cookie's value; needed with the session on POST requests."))
						.addSecuritySchemes(API_KEY, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
								.in(SecurityScheme.In.HEADER).name(ApiKeys.HEADER)
								.description("Service accounts only: rbk_<key id>_<secret>.")));
	}

	/** Adds "Allowed callers: ..." and the matching security requirements to every operation. */
	@Bean
	OpenApiCustomizer accessRulesInDescriptions() {
		return openApi -> {
			if (openApi.getPaths() == null) {
				return;
			}
			openApi.getPaths().forEach((path, item) -> operations(item).forEach((method, operation) -> {
				Optional<AccessRules.Rule> rule = AccessRules.find(HttpMethod.valueOf(method.name()), path);
				String allowed = rule.map(AccessRules.Rule::describe).orElse("nobody (no rule: denied by default)");
				String description = operation.getDescription() == null ? "" : operation.getDescription() + "\n\n";
				operation.setDescription(description + "**Allowed callers:** " + allowed + ".");
				operation.setSecurity(rule.map(OpenApiConfig::security).orElse(List.of()));
			}));
		};
	}

	private static List<SecurityRequirement> security(AccessRules.Rule rule) {
		if (rule.anyone()) {
			return List.of();
		}
		boolean people = rule.allowed().stream().anyMatch(caller -> caller != AccessRules.Caller.service);
		boolean service = rule.allowed().contains(AccessRules.Caller.service);
		boolean write = !rule.method().equals(HttpMethod.GET);
		List<SecurityRequirement> requirements = new ArrayList<>();
		if (people) {
			SecurityRequirement session = new SecurityRequirement().addList(SESSION);
			requirements.add(write ? session.addList(CSRF) : session);
		}
		if (service) {
			requirements.add(new SecurityRequirement().addList(API_KEY));
		}
		return requirements;
	}

	private static Map<PathItem.HttpMethod, Operation> operations(PathItem item) {
		return item.readOperationsMap();
	}
}
