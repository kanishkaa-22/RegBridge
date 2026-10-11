package com.regbridge.core.applicability;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.applicability.ApplicabilityItem.Person;
import com.regbridge.core.common.audit.AuditEvent;
import com.regbridge.core.common.audit.AuditQueries;
import com.regbridge.core.common.audit.AuditQueries.AuditedTable;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.mapping.MappingHistoryService;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Read-only: list (1 statement + count), detail (1), history from audit_log (1). */
@Service
@Transactional(readOnly = true)
public class ApplicabilityReadService {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	static final SortOptions SORT = SortOptions.of("d.id",
			List.of(SortOptions.key("createdAt", "d.createdAt"),
					SortOptions.nullableKey("reviewedAt", "d.reviewedAt"),
					SortOptions.key("status", "d.status"),
					SortOptions.key("kind", "d.kind"),
					SortOptions.key("section", "r.section"),
					SortOptions.key("product", "p.code")),
			Sort.by(Sort.Order.desc("createdAt")));

	private final ApplicabilityQueries queries;
	private final AuditQueries auditQueries;

	public ApplicabilityReadService(ApplicabilityQueries queries, AuditQueries auditQueries) {
		this.queries = queries;
		this.auditQueries = auditQueries;
	}

	public PageResponse<ApplicabilityItem> list(ApplicabilityQueries.Filter filter, Pageable pageable) {
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		return PageResponse.of(queries.list(filter, sort, pageable).map(ApplicabilityItem::of), sort.applied());
	}

	public ApplicabilityItem get(UUID id) {
		return queries.byId(id).map(ApplicabilityItem::of).orElseThrow(() -> new ApplicabilityNotFoundException(id));
	}

	/** Every audit event of one record, oldest first. 404 only if the audit log has never seen this id. */
	public ApplicabilityHistory history(UUID id) {
		List<AuditEvent> events = auditQueries.historyById(AuditedTable.applicability_decision, id);
		if (events.isEmpty()) {
			throw new ApplicabilityNotFoundException(id);
		}
		List<ApplicabilityHistory.Event> timeline = new ArrayList<>();
		for (AuditEvent event : events) {
			timeline.add(new ApplicabilityHistory.Event(event.auditId(), event.action(), event.changedAt(),
					event.actorId() == null ? null : new Person(event.actorId(), event.actorName()),
					summary(event), event.changes()));
		}
		return new ApplicabilityHistory(id, timeline);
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
		String reason = text(after, "reason");
		String because = reason == null ? "." : ": " + MappingHistoryService.quoted(reason);
		String carriedFrom = text(after, "carried_forward_from");
		String sentence = "withdrawal".equals(text(after, "kind"))
				? "Withdrawal of decision " + text(after, "supersedes_id") + " proposed by " + who + because
				: carriedFrom != null
						? "Carried forward as not applicable by " + who + " from decision " + carriedFrom + because
						: "Proposed as not applicable by " + who + because;
		String status = text(after, "status");
		return status == null || status.equals("pending") ? sentence : sentence + " Inserted already " + status + ".";
	}

	private static String updateSummary(String who, JsonNode before, JsonNode after, String changes) {
		String oldStatus = text(before, "status");
		String newStatus = text(after, "status");
		String comment = text(after, "review_comment");
		if ("pending".equals(oldStatus) && "confirmed".equals(newStatus)) {
			return "Confirmed by " + who
					+ (comment == null ? " without a comment." : " with comment " + MappingHistoryService.quoted(comment));
		}
		if ("pending".equals(oldStatus) && "rejected".equals(newStatus)) {
			return "Rejected by " + who + (comment == null ? "." : ": " + MappingHistoryService.quoted(comment));
		}
		List<String> fields = new ArrayList<>();
		parse(changes).forEach(change -> fields.add(change.get("field").asString()));
		return "Updated by " + who + (fields.isEmpty() ? " (no visible change)." : ": " + String.join(", ", fields) + ".");
	}

	private static String who(AuditEvent event) {
		if (event.actorId() == null) {
			return "an unknown actor";
		}
		return event.actorName() != null ? event.actorName()
				: "user " + event.actorId() + " (no longer in app_user)";
	}

	private static JsonNode parse(String json) {
		return JSON.readTree(json == null ? "{}" : json);
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.get(field);
		return value == null || value.isNull() ? null : value.asString();
	}
}
