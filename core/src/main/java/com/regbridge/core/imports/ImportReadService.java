package com.regbridge.core.imports;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.audit.AuditEvent;
import com.regbridge.core.common.audit.AuditQueries;
import com.regbridge.core.common.audit.AuditQueries.AuditedTable;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.impact.WordDiff;
import com.regbridge.core.requirement.ContextPiece;
import com.regbridge.core.imports.ImportBatchDetail.ImpactPreview;
import com.regbridge.core.imports.ImportBatchDetail.Person;
import com.regbridge.core.imports.ImportBatchDetail.SectionRef;
import com.regbridge.core.mapping.MappingHistoryService;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Read-only: list (1 statement + count), detail (3; 1 for an unknown id), history from audit_log (1). */
@Service
@Transactional(readOnly = true)
public class ImportReadService {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	static final SortOptions SORT = SortOptions.of("b.id",
			List.of(SortOptions.key("createdAt", "b.created_at"),
					SortOptions.nullableKey("reviewedAt", "b.reviewed_at"),
					SortOptions.key("status", "b.status"),
					SortOptions.key("citation", "coalesce(g.citation, b.new_citation)")),
			Sort.by(Sort.Order.desc("createdAt")));

	private final ImportQueries queries;
	private final AuditQueries auditQueries;

	public ImportReadService(ImportQueries queries, AuditQueries auditQueries) {
		this.queries = queries;
		this.auditQueries = auditQueries;
	}

	public PageResponse<ImportBatchListItem> list(ImportQueries.Filter filter, Pageable pageable) {
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		return PageResponse.of(queries.list(filter, sort, pageable), sort.applied());
	}

	public ImportBatchDetail get(UUID id) {
		Object[] h = queries.header(id).orElseThrow(() -> new ResourceNotFoundException("import", id));
		List<ImportBatchDetail.Item> items = new ArrayList<>();
		long[] counts = new long[4];
		for (Object[] r : queries.itemDetails(id)) {
			ImportItemAction action = ImportItemAction.ofLabel((String) r[2]);
			counts[action.ordinal()]++;
			UUID matchedId = (UUID) r[7];
			boolean affects = action == ImportItemAction.changed || action == ImportItemAction.retire;
			String verbatimStatus = (String) r[16];
			ImportBatchDetail.Verbatim verbatim = verbatimStatus == null ? null : new ImportBatchDetail.Verbatim(
					VerbatimCheck.Status.valueOf(verbatimStatus), (Integer) r[17], Boolean.TRUE.equals(r[18]),
					(String) r[19], r[20] == null ? null : new ImportBatchDetail.SignOff((String) r[20],
							new Person((UUID) r[21], (String) r[22]), (Instant) r[23]));
			items.add(new ImportBatchDetail.Item((UUID) r[15], (Integer) r[0], (String) r[1], action, (Integer) r[3],
					(String) r[4],
					(BigDecimal) r[5], (String) r[6],
					matchedId == null ? null : new SectionRef(matchedId, (String) r[8], (Boolean) r[10]),
					action == ImportItemAction.changed ? WordDiff.diff((String) r[9], (String) r[6]) : List.of(),
					affects ? new ImpactPreview((Long) r[12], (Long) r[13], (Long) r[14]) : null,
					(UUID) r[11], verbatim, r[24] == null ? null : new Person((UUID) r[24], (String) r[25]),
					(String) r[26], ContextPiece.parse((String) r[27])));
		}
		List<SectionRef> notInBatch = queries.notInBatch(id);
		boolean isNew = (Boolean) h[2];
		UUID regulationId = (UUID) h[3];
		return new ImportBatchDetail(
				(UUID) h[0], ImportStatus.valueOf((String) h[1]), isNew ? "new_regulation" : "new_version", (String) h[31],
				regulationId == null ? null : new ImportBatchDetail.RegulationRef(regulationId, (String) h[4], (String) h[5]),
				isNew ? new ImportBatchDetail.NewRegulationRef((String) h[6], (String) h[7], (String) h[8], (String) h[9],
						(LocalDate) h[10], (LocalDate) h[11], (String) h[12]) : null,
				new ImportBatchDetail.DocumentRef((UUID) h[13], (String) h[14], (String) h[15], (String) h[16], (Long) h[17],
						(String) h[18], h[29] == null ? null : DocumentText.Status.valueOf((String) h[29]), (Integer) h[30]),
				new Person((UUID) h[19], (String) h[20]), (Instant) h[21],
				h[22] == null ? null : new Person((UUID) h[22], (String) h[23]), (Instant) h[24], (String) h[25],
				(UUID) h[26],
				new ImportBatchDetail.Counts(counts[0], counts[1], counts[2], counts[3]),
				counts[0] * (Long) h[28],
				items, notInBatch, (Boolean) h[27]);
	}

	/** The batch's audit events, oldest first. 404 only if the audit log has never seen this id. */
	public ImportHistory history(UUID id) {
		List<AuditEvent> events = auditQueries.historyById(AuditedTable.import_batch, id);
		if (events.isEmpty()) {
			throw new ResourceNotFoundException("import", id);
		}
		List<ImportHistory.Event> timeline = new ArrayList<>();
		for (AuditEvent event : events) {
			timeline.add(new ImportHistory.Event(event.auditId(), event.action(), event.changedAt(),
					event.actorId() == null ? null : new Person(event.actorId(), event.actorName()), summary(event),
					event.changes()));
		}
		return new ImportHistory(id, timeline);
	}

	static String summary(AuditEvent event) {
		String who = event.actorId() == null ? "an unknown actor"
				: event.actorName() != null ? event.actorName() : "user " + event.actorId() + " (no longer in app_user)";
		JsonNode before = parse(event.oldData());
		JsonNode after = parse(event.newData());
		String sentence = switch (event.action()) {
			case "INSERT" -> "Import proposed by " + who + ("true".equals(text(after, "is_new_regulation"))
					? " as new regulation " + text(after, "new_citation") + "." : ".");
			case "UPDATE" -> {
				String from = text(before, "status");
				String to = text(after, "status");
				String comment = text(after, "review_comment");
				if (!"pending".equals(from) || to == null || to.equals(from)) {
					yield "Updated by " + who + ".";
				}
				yield switch (to) {
					case "confirmed" -> "Confirmed by " + who
							+ (comment == null ? " without a comment." : " with comment " + MappingHistoryService.quoted(comment));
					case "rejected" -> "Rejected by " + who + (comment == null ? "." : ": " + MappingHistoryService.quoted(comment));
					case "cancelled" -> "Cancelled by " + who + (comment == null ? "." : ": " + MappingHistoryService.quoted(comment));
					default -> "Updated by " + who + ".";
				};
			}
			case "DELETE" -> "Deleted by " + who + ".";
			default -> event.action() + " by " + who + ".";
		};
		return event.actorId() == null ? sentence + " No actor was recorded (app.user_id was not set)." : sentence;
	}

	private static JsonNode parse(String json) {
		return JSON.readTree(json == null ? "{}" : json);
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.get(field);
		return value == null || value.isNull() ? null : value.asString();
	}
}
