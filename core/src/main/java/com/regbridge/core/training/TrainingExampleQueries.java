package com.regbridge.core.training;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.mapping.MappingOrigin;
import com.regbridge.core.mapping.MappingQueueItem.SuggestionRef;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.requirement.ContextPiece;
import com.regbridge.core.training.NotApplicableExample.ProductRef;
import com.regbridge.core.training.TrainingExample.ArtifactRef;
import com.regbridge.core.training.TrainingExample.RequirementRef;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/**
 * Read-only queries for the AI service's training data: one statement per page (texts included), plus a count
 * when the page doesn't show the total.
 */
@Repository
public class TrainingExampleQueries {

	/** Every requirement with the first wording of its supersedes chain (its family). */
	private static final String FAMILY = """
			with recursive family(id, family_id) as (
			    select id, id from requirement where supersedes_id is null
			    union all
			    select r.id, f.family_id from requirement r join family f on r.supersedes_id = f.id)
			""";

	private static final String REQUIREMENT_COLUMNS = """
			r.id as requirement_id, f.family_id, g.id as regulation_id, g.citation, r.section, r.verbatim_text,
			       r.context::text as requirement_context, r.is_current""";

	record Filter(MappingStatus status, Instant decidedAfter) {
	}

	private final EntityManager entityManager;

	public TrainingExampleQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** One page of decided mappings (approved or rejected; never pending). */
	public Page<TrainingExample> mappings(Filter filter, SortOptions.Resolved sort, Pageable pageable) {
		Map<String, Object> parameters = new HashMap<>();
		StringBuilder where = new StringBuilder("where m.status <> 'pending'\n");
		if (filter.status() != null) {
			where.append("and m.status = cast(:status as mapping_status)\n");
			parameters.put("status", filter.status().name());
		}
		if (filter.decidedAfter() != null) {
			where.append("and m.reviewed_at > :decidedAfter\n");
			parameters.put("decidedAfter", filter.decidedAfter());
		}
		NativeQuery<?> query = entityManager.createNativeQuery(FAMILY + """
				select m.id, m.status::text as status, m.reviewed_at, m.origin::text as origin, m.confidence, m.comment,
				       m.flags, m.carried_forward_from, s.id as run_id, s.model_name, s.model_version,
				       """ + REQUIREMENT_COLUMNS + """
				,
				       a.id as artifact_id, p.id as product_id, p.code as product_code, p.line_of_business,
				       a.type::text as artifact_type, a.artifact_code, a.version, a.title, a.body,
				       a.attributes::text as attributes, a.effective_date, a.expiration_date, m.is_synthetic
				from mapping m
				join requirement r on r.id = m.requirement_id
				join family f on f.id = r.id
				join regulation g on g.id = r.regulation_id
				join artifact a on a.id = m.artifact_id
				join product p on p.id = a.product_id
				left join suggestion_run s on s.id = m.suggestion_run_id
				""" + where + sort.orderBy())
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("status", StandardBasicTypes.STRING)
				.addScalar("reviewed_at", StandardBasicTypes.INSTANT)
				.addScalar("origin", StandardBasicTypes.STRING)
				.addScalar("confidence", StandardBasicTypes.BIG_DECIMAL)
				.addScalar("comment", StandardBasicTypes.STRING)
				.addScalar("flags", String[].class)
				.addScalar("carried_forward_from", StandardBasicTypes.UUID)
				.addScalar("run_id", StandardBasicTypes.UUID)
				.addScalar("model_name", StandardBasicTypes.STRING)
				.addScalar("model_version", StandardBasicTypes.STRING);
		addRequirementScalars(query)
				.addScalar("artifact_id", StandardBasicTypes.UUID)
				.addScalar("product_id", StandardBasicTypes.UUID)
				.addScalar("product_code", StandardBasicTypes.STRING)
				.addScalar("line_of_business", StandardBasicTypes.STRING)
				.addScalar("artifact_type", StandardBasicTypes.STRING)
				.addScalar("artifact_code", StandardBasicTypes.STRING)
				.addScalar("version", StandardBasicTypes.INTEGER)
				.addScalar("title", StandardBasicTypes.STRING)
				.addScalar("body", StandardBasicTypes.STRING)
				.addScalar("attributes", StandardBasicTypes.STRING)
				.addScalar("effective_date", StandardBasicTypes.LOCAL_DATE)
				.addScalar("expiration_date", StandardBasicTypes.LOCAL_DATE)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN);
		parameters.forEach(query::setParameter);
		List<TrainingExample> content = new ArrayList<>();
		for (Object row : query.setFirstResult((int) pageable.getOffset()).setMaxResults(pageable.getPageSize())
				.getResultList()) {
			Object[] r = (Object[]) row;
			content.add(new TrainingExample((UUID) r[0], MappingStatus.valueOf((String) r[1]), (Instant) r[2],
					MappingOrigin.valueOf((String) r[3]), (BigDecimal) r[4], (String) r[5],
					r[6] == null ? List.of() : List.of((String[]) r[6]), (UUID) r[7],
					r[8] == null ? null : new SuggestionRef((UUID) r[8], (String) r[9], (String) r[10]),
					requirement(r, 11),
					new ArtifactRef((UUID) r[19], (UUID) r[20], (String) r[21], (String) r[22],
							ArtifactType.valueOf((String) r[23]), (String) r[24], (Integer) r[25], (String) r[26],
							(String) r[27], (String) r[28], (LocalDate) r[29], (LocalDate) r[30]),
					(Boolean) r[31]));
		}
		return PagedQueries.page(content, pageable,
				() -> PagedQueries.nativeCount(entityManager, "select count(*) from mapping m\n" + where, parameters));
	}

	/** One page of confirmed not-applicable decisions, withdrawn ones included (marked). */
	public Page<NotApplicableExample> notApplicable(Instant decidedAfter, SortOptions.Resolved sort, Pageable pageable) {
		Map<String, Object> parameters = new HashMap<>();
		StringBuilder where = new StringBuilder("where d.kind = 'not_applicable' and d.status = 'confirmed'\n");
		if (decidedAfter != null) {
			where.append("and d.reviewed_at > :decidedAfter\n");
			parameters.put("decidedAfter", decidedAfter);
		}
		NativeQuery<?> query = entityManager.createNativeQuery(FAMILY + """
				select d.id, d.reviewed_at, d.reason,
				       exists (select 1 from applicability_decision w
				               where w.supersedes_id = d.id and w.kind = 'withdrawal' and w.status = 'confirmed') as withdrawn,
				       """ + REQUIREMENT_COLUMNS + """
				,
				       p.id as product_id, p.code as product_code, p.name as product_name, p.line_of_business,
				       d.is_synthetic
				from applicability_decision d
				join requirement r on r.id = d.requirement_id
				join family f on f.id = r.id
				join regulation g on g.id = r.regulation_id
				join product p on p.id = d.product_id
				""" + where + sort.orderBy())
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("reviewed_at", StandardBasicTypes.INSTANT)
				.addScalar("reason", StandardBasicTypes.STRING)
				.addScalar("withdrawn", StandardBasicTypes.BOOLEAN);
		addRequirementScalars(query)
				.addScalar("product_id", StandardBasicTypes.UUID)
				.addScalar("product_code", StandardBasicTypes.STRING)
				.addScalar("product_name", StandardBasicTypes.STRING)
				.addScalar("line_of_business", StandardBasicTypes.STRING)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN);
		parameters.forEach(query::setParameter);
		List<NotApplicableExample> content = new ArrayList<>();
		for (Object row : query.setFirstResult((int) pageable.getOffset()).setMaxResults(pageable.getPageSize())
				.getResultList()) {
			Object[] r = (Object[]) row;
			content.add(new NotApplicableExample((UUID) r[0], (Instant) r[1], (String) r[2], (Boolean) r[3],
					requirement(r, 4), new ProductRef((UUID) r[12], (String) r[13], (String) r[14], (String) r[15]),
					(Boolean) r[16]));
		}
		return PagedQueries.page(content, pageable, () -> PagedQueries.nativeCount(entityManager,
				"select count(*) from applicability_decision d\n" + where, parameters));
	}

	private static NativeQuery<?> addRequirementScalars(NativeQuery<?> query) {
		return query
				.addScalar("requirement_id", StandardBasicTypes.UUID)
				.addScalar("family_id", StandardBasicTypes.UUID)
				.addScalar("regulation_id", StandardBasicTypes.UUID)
				.addScalar("citation", StandardBasicTypes.STRING)
				.addScalar("section", StandardBasicTypes.STRING)
				.addScalar("verbatim_text", StandardBasicTypes.STRING)
				.addScalar("requirement_context", StandardBasicTypes.STRING)
				.addScalar("is_current", StandardBasicTypes.BOOLEAN);
	}

	/** The 8 requirement columns starting at index i. */
	private static RequirementRef requirement(Object[] r, int i) {
		return new RequirementRef((UUID) r[i], (UUID) r[i + 1], (UUID) r[i + 2], (String) r[i + 3], (String) r[i + 4],
				(String) r[i + 5], ContextPiece.parse((String) r[i + 6]), (Boolean) r[i + 7]);
	}
}
