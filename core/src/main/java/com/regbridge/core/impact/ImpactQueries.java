package com.regbridge.core.impact;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.BasicTypeReference;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/**
 * Reads change_impacts(today, due_soon_days) (V6): native SQL through Hibernate, so the statement-count
 * tests see it. Optional filters are fixed SQL fragments with bound parameters.
 */
@Repository
public class ImpactQueries {

	/** Optional filters; today and dueSoonDays are always set. */
	public record Filter(LocalDate today, int dueSoonDays, UUID regulationId, UUID productId, ImpactType type,
			ImpactState state, ImpactUrgency urgency) {
	}

	/** Every count of the summary, from one statement. */
	public record SummaryRow(long total, long open, long resolved, long requirementOpen, long requirementResolved,
			long artifactOpen, long artifactResolved, long openNone, long openPending, long overdue, long dueSoon,
			long upcoming, long noEndDate, long supersededRequirementsWithItems, long artifactFamiliesWithItems, long synthetic) {
	}

	/** The function's columns and their types, in order (= the ImpactRow components). */
	private static final Map<String, BasicTypeReference<?>> COLUMNS = new LinkedHashMap<>();

	static {
		COLUMNS.put("item_id", StandardBasicTypes.UUID);
		COLUMNS.put("source_kind", StandardBasicTypes.STRING);
		COLUMNS.put("impact_type", StandardBasicTypes.STRING);
		COLUMNS.put("regulation_id", StandardBasicTypes.UUID);
		COLUMNS.put("citation", StandardBasicTypes.STRING);
		COLUMNS.put("product_id", StandardBasicTypes.UUID);
		COLUMNS.put("product_code", StandardBasicTypes.STRING);
		COLUMNS.put("old_requirement_id", StandardBasicTypes.UUID);
		COLUMNS.put("old_section", StandardBasicTypes.STRING);
		COLUMNS.put("new_requirement_id", StandardBasicTypes.UUID);
		COLUMNS.put("new_section", StandardBasicTypes.STRING);
		COLUMNS.put("old_text", StandardBasicTypes.STRING);
		COLUMNS.put("new_text", StandardBasicTypes.STRING);
		COLUMNS.put("source_artifact_id", StandardBasicTypes.UUID);
		COLUMNS.put("source_artifact_type", StandardBasicTypes.STRING);
		COLUMNS.put("source_artifact_code", StandardBasicTypes.STRING);
		COLUMNS.put("source_artifact_version", StandardBasicTypes.INTEGER);
		COLUMNS.put("source_expiration_date", StandardBasicTypes.LOCAL_DATE);
		COLUMNS.put("target_artifact_id", StandardBasicTypes.UUID);
		COLUMNS.put("target_artifact_version", StandardBasicTypes.INTEGER);
		COLUMNS.put("target_effective_date", StandardBasicTypes.LOCAL_DATE);
		COLUMNS.put("source_reviewed_by", StandardBasicTypes.STRING);
		COLUMNS.put("source_reviewed_at", StandardBasicTypes.INSTANT);
		COLUMNS.put("progress", StandardBasicTypes.STRING);
		COLUMNS.put("state", StandardBasicTypes.STRING);
		COLUMNS.put("decision_mapping_id", StandardBasicTypes.UUID);
		COLUMNS.put("decision_applicability_id", StandardBasicTypes.UUID);
		COLUMNS.put("carried_forward", StandardBasicTypes.BOOLEAN);
		COLUMNS.put("urgency", StandardBasicTypes.STRING);
		COLUMNS.put("change_date", StandardBasicTypes.LOCAL_DATE);
		COLUMNS.put("is_synthetic", StandardBasicTypes.BOOLEAN);
	}

	private static final String SUMMARY_COLUMNS = """
			count(*) as total,
			count(*) filter (where c.state = 'open') as open,
			count(*) filter (where c.state = 'resolved') as resolved,
			count(*) filter (where c.impact_type = 'requirement_superseded' and c.state = 'open') as requirement_open,
			count(*) filter (where c.impact_type = 'requirement_superseded' and c.state = 'resolved') as requirement_resolved,
			count(*) filter (where c.impact_type = 'artifact_new_version' and c.state = 'open') as artifact_open,
			count(*) filter (where c.impact_type = 'artifact_new_version' and c.state = 'resolved') as artifact_resolved,
			count(*) filter (where c.state = 'open' and c.progress = 'none') as open_none,
			count(*) filter (where c.state = 'open' and c.progress = 'pending') as open_pending,
			count(*) filter (where c.state = 'open' and c.urgency = 'overdue') as overdue,
			count(*) filter (where c.state = 'open' and c.urgency = 'due_soon') as due_soon,
			count(*) filter (where c.state = 'open' and c.urgency = 'upcoming') as upcoming,
			count(*) filter (where c.state = 'open' and c.urgency = 'no_end_date') as no_end_date,
			count(distinct c.new_requirement_id) filter (where c.impact_type = 'requirement_superseded')
			    as superseded_requirements_with_items,
			count(distinct c.product_id::text || '/' || c.source_artifact_type || '/' || c.source_artifact_code)
			    filter (where c.impact_type = 'artifact_new_version') as artifact_families_with_items,
			count(*) filter (where c.is_synthetic) as synthetic
			""";

	private final EntityManager entityManager;

	public ImpactQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** One page of items: 1 statement, plus a count when the page doesn't show the total. */
	public Page<ImpactRow> items(Filter filter, SortOptions.Resolved sort, Pageable pageable) {
		Map<String, Object> parameters = new HashMap<>();
		String from = "from change_impacts(cast(:today as date), :dueSoonDays) c\n" + where(filter, parameters);
		NativeQuery<?> query = entityManager.createNativeQuery(
				"select " + String.join(", ", COLUMNS.keySet().stream().map(column -> "c." + column).toList()) + "\n"
						+ from + sort.orderBy())
				.unwrap(NativeQuery.class);
		COLUMNS.forEach(query::addScalar);
		parameters.forEach(query::setParameter);
		List<ImpactRow> content = query
				.setFirstResult((int) pageable.getOffset())
				.setMaxResults(pageable.getPageSize())
				.getResultList().stream()
				.map(row -> toRow((Object[]) row))
				.toList();
		return PagedQueries.page(content, pageable,
				() -> PagedQueries.nativeCount(entityManager, "select count(*) " + from, parameters));
	}

	/** Every summary count in one statement. */
	public SummaryRow summary(Filter filter) {
		Map<String, Object> parameters = new HashMap<>();
		NativeQuery<?> query = entityManager.createNativeQuery("select " + SUMMARY_COLUMNS
				+ "from change_impacts(cast(:today as date), :dueSoonDays) c\n" + where(filter, parameters))
				.unwrap(NativeQuery.class);
		List<String> columns = List.of("total", "open", "resolved", "requirement_open", "requirement_resolved",
				"artifact_open", "artifact_resolved", "open_none", "open_pending", "overdue", "due_soon", "upcoming",
				"no_end_date", "superseded_requirements_with_items", "artifact_families_with_items", "synthetic");
		columns.forEach(column -> query.addScalar(column, StandardBasicTypes.LONG));
		parameters.forEach(query::setParameter);
		Object[] r = (Object[]) query.getSingleResult();
		return new SummaryRow((Long) r[0], (Long) r[1], (Long) r[2], (Long) r[3], (Long) r[4], (Long) r[5],
				(Long) r[6], (Long) r[7], (Long) r[8], (Long) r[9], (Long) r[10], (Long) r[11], (Long) r[12],
				(Long) r[13], (Long) r[14], (Long) r[15]);
	}

	private static String where(Filter filter, Map<String, Object> parameters) {
		parameters.put("today", filter.today());
		parameters.put("dueSoonDays", filter.dueSoonDays());
		StringBuilder where = new StringBuilder("where true\n");
		if (filter.regulationId() != null) {
			where.append("and c.regulation_id = :regulationId\n");
			parameters.put("regulationId", filter.regulationId());
		}
		if (filter.productId() != null) {
			where.append("and c.product_id = :productId\n");
			parameters.put("productId", filter.productId());
		}
		if (filter.type() != null) {
			where.append("and c.impact_type = :type\n");
			parameters.put("type", filter.type().name());
		}
		if (filter.state() != null) {
			where.append("and c.state = :state\n");
			parameters.put("state", filter.state().name());
		}
		if (filter.urgency() != null) {
			where.append("and c.urgency = :urgency\n");
			parameters.put("urgency", filter.urgency().name());
		}
		return where.toString();
	}

	private static ImpactRow toRow(Object[] r) {
		return new ImpactRow((UUID) r[0], (String) r[1], (String) r[2], (UUID) r[3], (String) r[4], (UUID) r[5],
				(String) r[6], (UUID) r[7], (String) r[8], (UUID) r[9], (String) r[10], (String) r[11], (String) r[12],
				(UUID) r[13], (String) r[14], (String) r[15], (Integer) r[16], (LocalDate) r[17], (UUID) r[18],
				(Integer) r[19], (LocalDate) r[20], (String) r[21], (Instant) r[22], (String) r[23], (String) r[24],
				(UUID) r[25], (UUID) r[26], (Boolean) r[27], (String) r[28], (LocalDate) r[29], (Boolean) r[30]);
	}
}
