package com.regbridge.core.requirement;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/**
 * Read-only requirement queries: the plain list (JPQL), the keyword search and the version
 * history (native SQL: PostgreSQL full-text search and recursive queries have no JPQL form).
 * Native queries still run through Hibernate, so the statement-count tests see them.
 */
@Repository
public class RequirementQueries {

	private final EntityManager entityManager;

	public RequirementQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** One page of requirements without search: 1 statement, plus a count when needed. */
	public Page<RequirementListItem> list(UUID regulationId, boolean currentOnly, SortOptions.Resolved sort,
			Pageable pageable) {
		List<String> conditions = new ArrayList<>();
		Map<String, Object> parameters = new HashMap<>();
		if (currentOnly) {
			conditions.add("r.current = true");
		}
		if (regulationId != null) {
			conditions.add("g.id = :regulationId");
			parameters.put("regulationId", regulationId);
		}
		String where = conditions.isEmpty() ? "" : "where " + String.join(" and ", conditions) + "\n";
		return PagedQueries.jpql(entityManager, """
				select new com.regbridge.core.requirement.RequirementListItem(
				    r.id, g.id, g.citation, r.section, r.verbatimText, r.context, r.current, r.retrievalDate,
				    r.synthetic)
				from Requirement r join r.regulation g
				""" + where + sort.orderBy(),
				"select count(r) from Requirement r join r.regulation g " + where,
				parameters, RequirementListItem.class, pageable);
	}

	/**
	 * Keyword search on the generated search_tsv column (GIN index). websearch_to_tsquery reads
	 * input like a web search box (AND by default, "phrase", -exclude, or) and never raises a
	 * syntax error. Ranked by ts_rank_cd: words close together rank higher.
	 */
	public Page<RequirementListItem> search(String q, UUID regulationId, boolean currentOnly,
			SortOptions.Resolved sort, Pageable pageable) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("q", q);
		StringBuilder from = new StringBuilder("""
				from requirement r
				join regulation g on g.id = r.regulation_id
				cross join websearch_to_tsquery('english', :q) as query
				where r.search_tsv @@ query
				""");
		if (currentOnly) {
			from.append("and r.is_current\n");
		}
		if (regulationId != null) {
			from.append("and r.regulation_id = :regulationId\n");
			parameters.put("regulationId", regulationId);
		}
		NativeQuery<?> query = entityManager.createNativeQuery("""
				select r.id as id, r.regulation_id as regulation_id, g.citation as citation, r.section as section,
				       r.verbatim_text as verbatim_text, r.context::text as context, r.is_current as is_current,
				       r.retrieval_date as retrieval_date, ts_rank_cd(r.search_tsv, query) as rank,
				       r.is_synthetic as is_synthetic
				""" + from + sort.orderBy())
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("regulation_id", StandardBasicTypes.UUID)
				.addScalar("citation", StandardBasicTypes.STRING)
				.addScalar("section", StandardBasicTypes.STRING)
				.addScalar("verbatim_text", StandardBasicTypes.STRING)
				.addScalar("context", StandardBasicTypes.STRING)
				.addScalar("is_current", StandardBasicTypes.BOOLEAN)
				.addScalar("retrieval_date", StandardBasicTypes.INSTANT)
				.addScalar("rank", StandardBasicTypes.FLOAT)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN);
		parameters.forEach(query::setParameter);
		List<RequirementListItem> content = query
				.setFirstResult((int) pageable.getOffset())
				.setMaxResults(pageable.getPageSize())
				.getResultList().stream()
				.map(row -> (Object[]) row)
				.map(row -> new RequirementListItem((UUID) row[0], (UUID) row[1], (String) row[2], (String) row[3],
						(String) row[4], ContextPiece.parse((String) row[5]), (Boolean) row[6], (Instant) row[7],
						(Float) row[8], (Boolean) row[9]))
				.toList();
		return PagedQueries.page(content, pageable,
				() -> PagedQueries.nativeCount(entityManager, "select count(*) " + from, parameters));
	}

	/** Requirement + regulation + regulator in one statement. */
	public Optional<RequirementDetailRow> findDetail(UUID id) {
		return entityManager.createQuery("""
				select new com.regbridge.core.requirement.RequirementDetailRow(
				    r.id, r.section, r.verbatimText, r.context, r.source, r.url, r.retrievalDate, r.current, r.supersedesId,
				    r.synthetic, g.id, g.citation, g.title, g.docType, rg.code, g.synthetic)
				from Requirement r join r.regulation g join g.regulator rg
				where r.id = :id
				""", RequirementDetailRow.class)
				.setParameter("id", id)
				.getResultStream()
				.findFirst();
	}

	/**
	 * The whole supersedes chain this requirement belongs to, oldest first, in one statement:
	 * walks supersedes_id back to the first version and forward to the newest. supersedes_id is
	 * unique (V1), so the chain is a simple line; the step limit guards against bad data.
	 */
	public List<RequirementDetail.Version> history(UUID id) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				with recursive older as (
				    select r.id, r.supersedes_id, 0 as step from requirement r where r.id = :id
				    union all
				    select p.id, p.supersedes_id, o.step - 1
				    from requirement p join older o on p.id = o.supersedes_id
				    where o.step > -1000
				), newer as (
				    select r.id, 0 as step from requirement r where r.id = :id
				    union all
				    select n.id, w.step + 1
				    from requirement n join newer w on n.supersedes_id = w.id
				    where w.step < 1000
				), chain as (
				    select id, step from older
				    union
				    select id, step from newer
				)
				select r.id as id, r.section as section, r.verbatim_text as verbatim_text, r.is_current as is_current,
				       r.supersedes_id as supersedes_id, r.retrieval_date as retrieval_date,
				       r.is_synthetic as is_synthetic
				from chain c join requirement r on r.id = c.id
				order by c.step
				""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("section", StandardBasicTypes.STRING)
				.addScalar("verbatim_text", StandardBasicTypes.STRING)
				.addScalar("is_current", StandardBasicTypes.BOOLEAN)
				.addScalar("supersedes_id", StandardBasicTypes.UUID)
				.addScalar("retrieval_date", StandardBasicTypes.INSTANT)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN);
		query.setParameter("id", id);
		return query.getResultList().stream()
				.map(row -> (Object[]) row)
				.map(row -> new RequirementDetail.Version((UUID) row[0], (String) row[1], (String) row[2],
						(Boolean) row[3], (UUID) row[4], (Instant) row[5], (Boolean) row[6], List.of()))
				.toList();
	}
}
