package com.regbridge.core.coverage;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/**
 * Reads the coverage_cells(asOf) function (V4): native SQL through Hibernate, so the
 * statement-count tests see it. Optional filters are fixed SQL fragments with bound parameters.
 */
@Repository
public class CoverageQueries {

	/** Optional filters; asOf is always set. */
	public record Filter(LocalDate asOf, UUID regulationId, UUID productId, CoverageStatus status,
			CoverageReason reason) {
	}

	/** One aggregated row of the summary query: dimension (total, product, regulation, requirements), key and counts. */
	public record SummaryRow(String dimension, UUID id, String label, long covered, long pending, long uncovered,
			long noMappings, long allRejected, long approvedVersionNotInForce, long onlyExpiredVersions,
			long syntheticCells) {
	}

	private final EntityManager entityManager;

	public CoverageQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** One page of cells: 1 statement, plus a count when the page doesn't show the total. */
	public Page<CoverageCell> cells(Filter filter, SortOptions.Resolved sort, Pageable pageable) {
		Map<String, Object> parameters = new HashMap<>();
		String from = "from coverage_cells(cast(:asOf as date)) c\n" + where(filter, parameters);
		NativeQuery<?> query = entityManager.createNativeQuery("""
				select c.requirement_id, c.regulation_id, c.citation, c.section, c.product_id, c.product_code,
				       c.status, c.reason, c.approved_in_force, c.approved_other_versions, c.pending, c.rejected,
				       c.covering_artifacts, c.last_rejection_artifact, c.last_rejection_comment, c.last_rejected_at,
				       c.is_synthetic
				""" + from + sort.orderBy())
				.unwrap(NativeQuery.class)
				.addScalar("requirement_id", StandardBasicTypes.UUID)
				.addScalar("regulation_id", StandardBasicTypes.UUID)
				.addScalar("citation", StandardBasicTypes.STRING)
				.addScalar("section", StandardBasicTypes.STRING)
				.addScalar("product_id", StandardBasicTypes.UUID)
				.addScalar("product_code", StandardBasicTypes.STRING)
				.addScalar("status", StandardBasicTypes.STRING)
				.addScalar("reason", StandardBasicTypes.STRING)
				.addScalar("approved_in_force", StandardBasicTypes.INTEGER)
				.addScalar("approved_other_versions", StandardBasicTypes.INTEGER)
				.addScalar("pending", StandardBasicTypes.INTEGER)
				.addScalar("rejected", StandardBasicTypes.INTEGER)
				.addScalar("covering_artifacts", String[].class)
				.addScalar("last_rejection_artifact", StandardBasicTypes.STRING)
				.addScalar("last_rejection_comment", StandardBasicTypes.STRING)
				.addScalar("last_rejected_at", StandardBasicTypes.INSTANT)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN);
		parameters.forEach(query::setParameter);
		List<CoverageCell> content = query
				.setFirstResult((int) pageable.getOffset())
				.setMaxResults(pageable.getPageSize())
				.getResultList().stream()
				.map(row -> toCell((Object[]) row))
				.toList();
		return PagedQueries.page(content, pageable,
				() -> PagedQueries.nativeCount(entityManager, "select count(*) " + from, parameters));
	}

	/**
	 * Every summary count in one statement: the filtered cells are computed once (materialized CTE)
	 * and aggregated four ways (total, per product, per regulation, per requirement roll-up).
	 */
	public List<SummaryRow> summary(Filter filter) {
		Map<String, Object> parameters = new HashMap<>();
		String sql = """
				with c as materialized (
				    select * from coverage_cells(cast(:asOf as date)) c
				    %s
				), per_requirement as (
				    select requirement_id, bool_and(status = 'covered') as all_covered, bool_or(status = 'covered') as any_covered
				    from c group by requirement_id
				)
				select 'total' as dimension, null::uuid as id, null::text as label, %s from c
				union all
				select 'product', product_id, product_code, %s from c group by product_id, product_code
				union all
				select 'regulation', regulation_id, citation, %s from c group by regulation_id, citation
				union all
				select 'requirements', null::uuid, null::text,
				       count(*) filter (where all_covered), count(*) filter (where any_covered and not all_covered),
				       count(*) filter (where not any_covered), 0, 0, 0, 0, 0
				from per_requirement
				""".formatted(where(filter, parameters), COUNTS, COUNTS, COUNTS);
		NativeQuery<?> query = entityManager.createNativeQuery(sql)
				.unwrap(NativeQuery.class)
				.addScalar("dimension", StandardBasicTypes.STRING)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("label", StandardBasicTypes.STRING);
		for (String column : List.of("covered", "pending", "uncovered", "no_mappings", "all_rejected",
				"approved_version_not_in_force", "only_expired_versions", "synthetic_cells")) {
			query.addScalar(column, StandardBasicTypes.LONG);
		}
		parameters.forEach(query::setParameter);
		return query.getResultList().stream()
				.map(row -> (Object[]) row)
				.map(row -> new SummaryRow((String) row[0], (UUID) row[1], (String) row[2], (Long) row[3],
						(Long) row[4], (Long) row[5], (Long) row[6], (Long) row[7], (Long) row[8], (Long) row[9],
						(Long) row[10]))
				.toList();
	}

	/** Regulations that take effect after asOf (left out of the report), one statement. */
	public List<CoverageSummary.UpcomingRegulation> upcomingRegulations(LocalDate asOf, UUID regulationId) {
		TypedQuery<CoverageSummary.UpcomingRegulation> query = entityManager.createQuery("""
				select new com.regbridge.core.coverage.CoverageSummary$UpcomingRegulation(g.id, g.citation, g.effectiveDate)
				from Regulation g
				where g.effectiveDate > :asOf
				""" + (regulationId == null ? "" : "and g.id = :regulationId\n") + "order by g.effectiveDate, g.citation, g.id",
				CoverageSummary.UpcomingRegulation.class)
				.setParameter("asOf", asOf);
		if (regulationId != null) {
			query.setParameter("regulationId", regulationId);
		}
		return query.getResultList();
	}

	private static final String COUNTS = """
			count(*) filter (where status = 'covered') as covered,
			       count(*) filter (where status = 'pending') as pending,
			       count(*) filter (where status = 'uncovered') as uncovered,
			       count(*) filter (where reason = 'no_mappings') as no_mappings,
			       count(*) filter (where reason = 'all_rejected') as all_rejected,
			       count(*) filter (where reason = 'approved_version_not_in_force') as approved_version_not_in_force,
			       count(*) filter (where reason = 'only_expired_versions') as only_expired_versions,
			       count(*) filter (where is_synthetic) as synthetic_cells""";

	private static String where(Filter filter, Map<String, Object> parameters) {
		parameters.put("asOf", filter.asOf());
		StringBuilder where = new StringBuilder("where true\n");
		if (filter.regulationId() != null) {
			where.append("and c.regulation_id = :regulationId\n");
			parameters.put("regulationId", filter.regulationId());
		}
		if (filter.productId() != null) {
			where.append("and c.product_id = :productId\n");
			parameters.put("productId", filter.productId());
		}
		if (filter.status() != null) {
			where.append("and c.status = :status\n");
			parameters.put("status", filter.status().name());
		}
		if (filter.reason() != null) {
			where.append("and c.reason = :reason\n");
			parameters.put("reason", filter.reason().name());
		}
		return where.toString();
	}

	private static CoverageCell toCell(Object[] row) {
		String lastArtifact = (String) row[13];
		CoverageCell.LastRejection lastRejection = lastArtifact == null ? null
				: new CoverageCell.LastRejection(lastArtifact, (String) row[14], (Instant) row[15]);
		return new CoverageCell((UUID) row[0], (UUID) row[1], (String) row[2], (String) row[3], (UUID) row[4],
				(String) row[5], CoverageStatus.valueOf((String) row[6]),
				row[7] == null ? null : CoverageReason.valueOf((String) row[7]),
				(Integer) row[8], (Integer) row[9], (Integer) row[10], (Integer) row[11],
				row[12] == null ? List.of() : Arrays.asList((String[]) row[12]),
				lastRejection, CoverageService.APPLICABILITY, (Boolean) row[16]);
	}
}
