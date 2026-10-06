package com.regbridge.core.requirement;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.requirement.RegulationDetail.RequirementSummary;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/**
 * Read-only regulation queries. Optional filters are added as fixed JPQL fragments with bound
 * parameters; the ORDER BY comes from {@link SortOptions} (allowed keys only).
 */
@Repository
public class RegulationQueries {

	private static final String LIST_SELECT = """
			select new com.regbridge.core.requirement.RegulationListItem(
			    g.id, g.citation, g.title, g.docType, g.publishedDate, g.effectiveDate, g.repealedDate, rg.code,
			    (select count(r) from Requirement r where r.regulation = g and r.current = true),
			    g.synthetic)
			from Regulation g join g.regulator rg
			""";

	private final EntityManager entityManager;

	public RegulationQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** One page of regulations: 1 statement, plus a count when the page doesn't show the total. */
	public Page<RegulationListItem> list(String regulatorCode, String docType, SortOptions.Resolved sort,
			Pageable pageable) {
		List<String> conditions = new ArrayList<>();
		Map<String, Object> parameters = new HashMap<>();
		if (regulatorCode != null) {
			conditions.add("upper(rg.code) = upper(:regulatorCode)");
			parameters.put("regulatorCode", regulatorCode);
		}
		if (docType != null) {
			conditions.add("g.docType = :docType");
			parameters.put("docType", docType);
		}
		String where = conditions.isEmpty() ? "" : "where " + String.join(" and ", conditions) + "\n";
		return PagedQueries.jpql(entityManager,
				LIST_SELECT + where + sort.orderBy(),
				"select count(g) from Regulation g join g.regulator rg " + where,
				parameters, RegulationListItem.class, pageable);
	}

	/** Regulation + regulator in one statement. */
	public Optional<RegulationDetailRow> findDetail(UUID id) {
		return entityManager.createQuery("""
				select new com.regbridge.core.requirement.RegulationDetailRow(
				    g.id, g.citation, g.title, g.docType, g.publishedDate, g.effectiveDate, g.repealedDate, g.url,
				    g.synthetic, rg.code, rg.name, rg.jurisdiction, rg.synthetic)
				from Regulation g join g.regulator rg
				where g.id = :id
				""", RegulationDetailRow.class)
				.setParameter("id", id)
				.getResultStream()
				.findFirst();
	}

	/** All requirements of a regulation (current and superseded), one statement. Old wording before current. */
	public List<RequirementSummary> requirementsOf(UUID regulationId) {
		return entityManager.createQuery("""
				select new com.regbridge.core.requirement.RegulationDetail$RequirementSummary(
				    r.id, r.section, r.current, r.retrievalDate, r.synthetic)
				from Requirement r
				where r.regulation.id = :regulationId
				order by r.section, r.current, r.id
				""", RequirementSummary.class)
				.setParameter("regulationId", regulationId)
				.getResultList();
	}
}
