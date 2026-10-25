package com.regbridge.core.security;

import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonRawValue;
import com.fasterxml.jackson.databind.JavaType;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.customizers.PropertyCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.beans.factory.annotation.Value;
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

	static {
		// the logged-in user (@AuthenticationPrincipal) is not a request parameter; flat parameter objects would
		// otherwise list its fields as query parameters
		SpringDocUtils.getConfig().addRequestWrapperToIgnore(AuthenticatedUser.class);
	}

	static final String SESSION = "session";
	static final String CSRF = "csrf";
	static final String API_KEY = "apiKey";

	static final String PROBLEM = "ProblemDetail";
	/** Temporary marker between the two customizers: a property Jackson may leave out (not required). */
	private static final String OPTIONAL = "x-regbridge-optional";
	/** Temporary marker: a String field sent as raw JSON (@JsonRawValue). */
	private static final String RAW = "x-regbridge-raw-json";

	@Bean
	OpenAPI regbridgeOpenApi(@Value(SecurityConfig.SESSION_COOKIE_SETTING) String sessionCookie) {
		return new OpenAPI()
				// a relative server, so the description is the same wherever it is generated (the UI's snapshot)
				.servers(List.of(new Server().url("/")))
				.info(new Info().title("RegBridge API").version("v1").description("""
						Compliance mapping for Indian general insurance (IRDAI). People log in with POST \
						/api/auth/login (session cookie %s) and send the XSRF-TOKEN cookie's value in \
						the X-XSRF-TOKEN header on every POST; service accounts send X-API-Key. Errors are Problem \
						Details (RFC 9457) with type urn:regbridge:problem:<name>. Each operation lists who may call it.""".formatted(sessionCookie)))
				.components(new Components()
						.addSecuritySchemes(SESSION, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
								.in(SecurityScheme.In.COOKIE).name(sessionCookie)
								.description("Set by POST /api/auth/login (HttpOnly)."))
						.addSecuritySchemes(CSRF, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
								.in(SecurityScheme.In.HEADER).name("X-XSRF-TOKEN")
								.description("The XSRF-TOKEN cookie's value; needed with the session on POST requests."))
						.addSecuritySchemes(API_KEY, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
								.in(SecurityScheme.In.HEADER).name(ApiKeys.HEADER)
								.description("Service accounts only: rbk_<key id>_<secret>.")));
	}

	/** Added by the customizer that references it: springdoc drops schemas it thinks are unused before that. */
	private static Schema<?> problemSchema() {
		return new ObjectSchema()
				.description("Problem Details (RFC 9457). Some types add members, e.g. mappingId, reviewedBy, "
						+ "retryAfterSeconds.")
				.addProperty("type", new StringSchema().example("urn:regbridge:problem:mapping-already-decided"))
				.addProperty("title", new StringSchema())
				.addProperty("status", new IntegerSchema())
				.addProperty("detail", new StringSchema())
				.addProperty("instance", new StringSchema())
				.additionalProperties(true)
				.required(List.of("type", "title", "status"));
	}

	/**
	 * Stable operation ids: controller + method, e.g. mappingApprove, userAdminCreate. Springdoc's default (list,
	 * list_1, ...) depends on scan order, which would make the committed snapshot flaky.
	 */
	@Bean
	OperationCustomizer stableOperationIds() {
		return (operation, handlerMethod) -> {
			String controller = handlerMethod.getBeanType().getSimpleName().replace("Controller", "");
			String method = handlerMethod.getMethod().getName();
			operation.setOperationId(Character.toLowerCase(controller.charAt(0)) + controller.substring(1)
					+ Character.toUpperCase(method.charAt(0)) + method.substring(1));
			return operation;
		};
	}

	/**
	 * Honest types for the generated client. Every property is always present in the JSON (Jackson writes nulls), so
	 * all are required; a value may be null unless it is a primitive, a list or an id (records here never hold null
	 * there). Enums can be null too (a coverage cell's reason is null when the cell is covered): null is then also one
	 * of the enum's values. The UI's captured fixtures are checked against these rules (fixtures.test.ts). Exception: a field with @JsonInclude(NON_NULL) is left out when null, so it is not required.
	 * List elements are never null (allPropertiesRequired). Request bodies get the same treatment: send null for what
	 * you leave out.
	 */
	@Bean
	PropertyCustomizer nullableReferences() {
		return (declared, type) -> {
			Schema<?> property = declared;
			Annotation[] annotations = type.getCtxAnnotations();
			if (annotation(annotations, JsonRawValue.class) != null) {
				property.addExtension(RAW, true); // typed in allPropertiesRequired, once swagger has added any items
			}
			if (omittedWhenEmpty(annotations)) {
				// Jackson leaves this field out when it is null (e.g. body without includeBody): not required
				property.addExtension(OPTIONAL, true);
			}
			Class<?> raw = rawClass(type.getType());
			if (raw == null || raw.isPrimitive() || raw.isArray()
					|| Collection.class.isAssignableFrom(raw) || "id".equals(type.getPropertyName())) {
				return property;
			}
			if (property.get$ref() != null) {
				Schema<Object> nullType = new Schema<>();
				nullType.addType("null");
				return new Schema<>().anyOf(List.of(new Schema<>().$ref(property.get$ref()), nullType));
			}
			if (property.getEnum() != null && !property.getEnum().contains(null)) {
				addNullToEnum(property);
			}
			if (property.getTypes() != null && !property.getTypes().isEmpty()) {
				property.addType("null");
			}
			else if (property.getType() != null) {
				property.setTypes(new LinkedHashSet<>(List.of(property.getType(), "null")));
			}
			return property;
		};
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static void addNullToEnum(Schema property) {
		List values = new ArrayList(property.getEnum());
		values.add(null);
		property.setEnum(values);
	}

	@Bean
	OpenApiCustomizer allPropertiesRequired() {
		return openApi -> {
			if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
				return;
			}
			openApi.getComponents().getSchemas().forEach((name, schema) -> {
				if (!PROBLEM.equals(name) && schema.getProperties() != null && !schema.getProperties().isEmpty()) {
					TreeSet<String> required = new TreeSet<>();
					schema.getProperties().replaceAll((property, value) -> {
						Schema<?> marked = (Schema<?>) value;
						if (marked.getExtensions() != null && marked.getExtensions().remove(RAW) != null) {
							Schema<?> typed = rawJson(marked);
							if (marked.getExtensions().containsKey(OPTIONAL)) {
								typed.addExtension(OPTIONAL, true);
							}
							return typed;
						}
						return value;
					});
					schema.getProperties().forEach((property, value) -> {
						Schema<?> propertySchema = (Schema<?>) value;
						if (propertySchema.getExtensions() != null && propertySchema.getExtensions().remove(OPTIONAL) != null) {
							if (propertySchema.getExtensions().isEmpty()) {
								propertySchema.setExtensions(null);
							}
						}
						else {
							required.add(String.valueOf(property));
						}
						nonNullItems(propertySchema);
					});
					schema.setRequired(required.isEmpty() ? null : new ArrayList<>(required));
				}
			});
		};
	}

	/** The elements of a list are never null (the property customizer also reaches them; undo it there). */
	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static void nonNullItems(Schema property) {
		Schema items = property.getItems();
		if (items == null) {
			return;
		}
		if (items.getAnyOf() != null) {
			List<Schema> withoutNull = ((List<Schema>) items.getAnyOf()).stream()
					.filter(option -> option.getTypes() == null || !option.getTypes().contains("null")).toList();
			if (withoutNull.size() == 1) {
				property.setItems(withoutNull.getFirst());
			}
		}
		else if (items.getTypes() != null) {
			items.getTypes().remove("null");
		}
	}

	/**
	 * A String field sent as raw JSON (@JsonRawValue) is not a string in the JSON: an array when the field declares
	 * @ArraySchema (swagger has added its items by now; e.g. the histories' changes: AuditChange), otherwise a JSON
	 * object. Null stays possible.
	 */
	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static Schema rawJson(Schema declared) {
		Schema schema;
		if (declared.getItems() != null) {
			schema = new ArraySchema().items(declared.getItems());
			schema.setTypes(new LinkedHashSet<>(List.of("array", "null")));
		}
		else {
			schema = new ObjectSchema().additionalProperties(true);
			schema.setTypes(new LinkedHashSet<>(List.of("object", "null")));
		}
		schema.setDescription(declared.getDescription());
		return schema;
	}

	private static <A extends Annotation> A annotation(Annotation[] annotations, Class<A> type) {
		if (annotations != null) {
			for (Annotation annotation : annotations) {
				if (type.isInstance(annotation)) {
					return type.cast(annotation);
				}
			}
		}
		return null;
	}

	/** The histories' changes (AuditChange): added here, as springdoc would drop it as unused before. */
	private static Schema<?> auditChangeSchema() {
		Schema<Object> anyValue = new Schema<>();
		anyValue.setDescription("any JSON value, exactly as stored");
		return new ObjectSchema()
				.description("One changed field of an audit event.")
				.addProperty("field", new StringSchema())
				.addProperty("old", anyValue)
				.addProperty("new", anyValue)
				.required(List.of("field", "new", "old"));
	}

	/** @JsonInclude(NON_NULL / NON_ABSENT / NON_EMPTY) on the field: Jackson may leave it out of the JSON. */
	private static boolean omittedWhenEmpty(Annotation[] annotations) {
		if (annotations == null) {
			return false;
		}
		for (Annotation annotation : annotations) {
			if (annotation instanceof JsonInclude include && include.value() != JsonInclude.Include.ALWAYS
					&& include.value() != JsonInclude.Include.USE_DEFAULTS) {
				return true;
			}
		}
		return false;
	}

	private static Class<?> rawClass(Type type) {
		if (type instanceof Class<?> c) {
			return c;
		}
		if (type instanceof JavaType javaType) {
			return javaType.getRawClass();
		}
		return null;
	}

	/** Adds "Allowed callers: ..." and the matching security requirements to every operation. */
	@Bean
	OpenApiCustomizer accessRulesInDescriptions() {
		return openApi -> {
			if (openApi.getPaths() == null) {
				return;
			}
			openApi.getComponents().addSchemas(PROBLEM, problemSchema());
			openApi.getComponents().addSchemas("AuditChange", auditChangeSchema());
			openApi.getPaths().forEach((path, item) -> operations(item).forEach((method, operation) -> {
				Optional<AccessRules.Rule> rule = AccessRules.find(HttpMethod.valueOf(method.name()), path);
				String allowed = rule.map(AccessRules.Rule::describe).orElse("nobody (no rule: denied by default)");
				String description = operation.getDescription() == null ? "" : operation.getDescription() + "\n\n";
				operation.setDescription(description + "**Allowed callers:** " + allowed + ".");
				operation.setSecurity(rule.map(OpenApiConfig::security).orElse(List.of()));
				// every error is a Problem Detail (generated clients then type the error body)
				operation.getResponses().addApiResponse("4XX", new ApiResponse().description("Problem Details")
						.content(new Content().addMediaType("application/problem+json", new MediaType()
								.schema(new Schema<>().$ref("#/components/schemas/" + PROBLEM)))));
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
