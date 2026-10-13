package com.regbridge.core.mapping;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.audit.AuditEvent;
import com.regbridge.core.common.audit.AuditQueries;
import com.regbridge.core.common.audit.AuditQueries.AuditedTable;
import com.regbridge.core.mapping.MappingHistory.ArtifactRef;
import com.regbridge.core.mapping.MappingHistory.Current;
import com.regbridge.core.mapping.MappingHistory.Person;
import com.regbridge.core.mapping.MappingHistory.RequirementRef;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A mapping's history, built only from audit_log: 2 SQL statements (events + labels) however long the
 * history is, 1 for an unknown id. Read-only.
 */
@Service
@Transactional(readOnly = true)
public class MappingHistoryService {

	/** Decimals as BigDecimal, so confidence 0.610 keeps its scale. */
	private static final JsonMapper JSON = JsonMapper.builder()
			.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
			.build();

	private final AuditQueries auditQueries;
	private final MappingHistoryQueries historyQueries;

	public MappingHistoryService(AuditQueries auditQueries, MappingHistoryQueries historyQueries) {
		this.auditQueries = auditQueries;
		this.historyQueries = historyQueries;
	}

	/** 404 only if the audit log has never seen this mapping; a deleted mapping is still answered. */
	public MappingHistory history(UUID mappingId) {
		List<AuditEvent> events = auditQueries.historyById(AuditedTable.mapping, mappingId);
		if (events.isEmpty()) {
			throw new MappingNotFoundException(mappingId);
		}
		List<MappingHistory.Event> timeline = new ArrayList<>();
		for (AuditEvent event : events) {
			timeline.add(new MappingHistory.Event(event.auditId(), event.action(), event.changedAt(), actor(event),
					summary(event), event.changes()));
		}
		return new MappingHistory(mappingId, current(events.getLast()), timeline);
	}

	private Current current(AuditEvent last) {
		boolean deleted = last.action().equals("DELETE");
		JsonNode state = parse(deleted ? last.oldData() : last.newData());
		UUID createdBy = uuid(state, "created_by");
		UUID reviewer = uuid(state, "reviewer_id");
		UUID requirement = uuid(state, "requirement_id");
		UUID artifact = uuid(state, "artifact_id");
		UUID run = uuid(state, "suggestion_run_id");
		MappingHistoryQueries.Labels labels = historyQueries.labels(createdBy, reviewer, requirement, artifact, run);
		String status = text(state, "status");
		String origin = text(state, "origin");
		String reviewedAt = text(state, "reviewed_at");
		JsonNode confidence = state.get("confidence");
		return new Current(
				status == null ? null : MappingStatus.valueOf(status),
				origin == null ? null : MappingOrigin.valueOf(origin),
				confidence == null || confidence.isNull() ? null : confidence.decimalValue(),
				new RequirementRef(requirement, labels.citation(), labels.section()),
				new ArtifactRef(artifact, labels.productCode(), labels.artifactCode(), labels.artifactVersion()),
				createdBy == null ? null : new Person(createdBy, labels.createdByName()),
				reviewer == null ? null : new Person(reviewer, labels.reviewerName()),
				reviewedAt == null ? null : OffsetDateTime.parse(reviewedAt).toInstant(),
				text(state, "note"),
				text(state, "comment"),
				deleted,
				state.path("is_synthetic").asBoolean(false),
				last.auditId(),
				uuid(state, "carried_forward_from"),
				text(state, "rationale"),
				flags(state),
				run == null ? null : new MappingQueueItem.SuggestionRef(run, labels.modelName(), labels.modelVersion()));
	}

	// ---------------- plain-language summaries ----------------

	static String summary(AuditEvent event) {
		String who = who(event);
		JsonNode before = parse(event.oldData());
		JsonNode after = parse(event.newData());
		String sentence = switch (event.action()) {
			case "INSERT" -> insertSummary(who, after);
			case "UPDATE" -> updateSummary(who, before, after, event.changes());
			case "DELETE" -> "Deleted by " + who + ".";
			default -> event.action() + " by " + who + ".";
		};
		return event.actorId() == null ? sentence + " No actor was recorded (app.user_id was not set)." : sentence;
	}

	private static String insertSummary(String who, JsonNode after) {
		String origin = text(after, "origin");
		String status = text(after, "status");
		String sentence = switch (origin == null ? "" : origin) {
			case "ai_suggested" -> "Suggested by " + who + " (AI, confidence " + plain(after.get("confidence")) + ")"
					+ (text(after, "rationale") == null ? "." : ": " + quoted(text(after, "rationale")))
					+ (flags(after).isEmpty() ? "" : " Flags: " + String.join("; ", flags(after)) + ".");
			case "manual" -> "Created by " + who + " (manual) "
					+ (text(after, "note") == null ? "without a note." : "with note " + quoted(text(after, "note")));
			case "imported" -> "Imported by " + who + ".";
			case "carried_forward" -> "Carried forward by " + who + " from mapping " + text(after, "carried_forward_from")
					+ (text(after, "note") == null ? " without a note." : " with note " + quoted(text(after, "note")));
			default -> "Created by " + who + ".";
		};
		return status == null || status.equals("pending") ? sentence : sentence + " Inserted already " + status + ".";
	}

	private static String updateSummary(String who, JsonNode before, JsonNode after, String changes) {
		String oldStatus = text(before, "status");
		String newStatus = text(after, "status");
		String comment = text(after, "comment");
		if ("pending".equals(oldStatus) && "approved".equals(newStatus)) {
			return "Approved by " + who + (comment == null ? " without a comment." : " with comment " + quoted(comment));
		}
		if ("pending".equals(oldStatus) && "rejected".equals(newStatus)) {
			return "Rejected by " + who + (comment == null ? "." : ": " + quoted(comment));
		}
		List<String> fields = new ArrayList<>();
		parse(changes).forEach(change -> fields.add(change.get("field").asString()));
		return "Updated by " + who + (fields.isEmpty() ? " (no visible change)." : ": " + String.join(", ", fields) + ".");
	}

	/** “text”, ending the sentence with a full stop only if the quoted text doesn't end with one already. */
	public static String quoted(String text) {
		boolean punctuated = text.endsWith(".") || text.endsWith("!") || text.endsWith("?");
		return "“" + text + "”" + (punctuated ? "" : ".");
	}

	private static String who(AuditEvent event) {
		if (event.actorId() == null) {
			return "an unknown actor";
		}
		return event.actorName() != null ? event.actorName()
				: "user " + event.actorId() + " (no longer in app_user)";
	}

	private static Person actor(AuditEvent event) {
		return event.actorId() == null ? null : new Person(event.actorId(), event.actorName());
	}

	// ---------------- JSON helpers ----------------

	private static JsonNode parse(String json) {
		return JSON.readTree(json == null ? "{}" : json);
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.get(field);
		return value == null || value.isNull() ? null : value.asString();
	}

	/** The flags of an AI suggestion (a JSON array in the audit row), or an empty list. */
	private static List<String> flags(JsonNode node) {
		JsonNode value = node.get("flags");
		List<String> flags = new ArrayList<>();
		if (value != null && value.isArray()) {
			value.forEach(flag -> flags.add(flag.asString()));
		}
		return flags;
	}

	private static UUID uuid(JsonNode node, String field) {
		String value = text(node, field);
		return value == null ? null : UUID.fromString(value);
	}

	/** A number as written (0.610, not 0.61). */
	private static String plain(JsonNode number) {
		if (number == null || number.isNull()) {
			return "none";
		}
		BigDecimal value = number.decimalValue();
		return value.toPlainString();
	}
}
