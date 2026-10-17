package com.regbridge.core.artifact;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/**
 * Read-only artifact queries. Optional filters are fixed JPQL fragments with bound parameters;
 * the ORDER BY comes from {@link SortOptions}.
 */
@Repository
public class ArtifactQueries {

	private final EntityManager entityManager;

	public ArtifactQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/**
	 * One page of artifacts: 1 statement, plus a count when needed. "In force on d" uses the same
	 * half-open range as the database's validity column: effective <= d < expiration (or no expiration).
	 * includeBody adds body and attributes to each row (same statements).
	 */
	public Page<ArtifactListItem> list(UUID productId, ArtifactType type, LocalDate inForceOn, boolean includeBody,
			SortOptions.Resolved sort, Pageable pageable) {
		List<String> conditions = new ArrayList<>();
		Map<String, Object> parameters = new HashMap<>();
		if (productId != null) {
			conditions.add("p.id = :productId");
			parameters.put("productId", productId);
		}
		if (type != null) {
			conditions.add("a.type = :type");
			parameters.put("type", type);
		}
		if (inForceOn != null) {
			conditions.add("a.effectiveDate <= :inForceOn and (a.expirationDate is null or a.expirationDate > :inForceOn)");
			parameters.put("inForceOn", inForceOn);
		}
		String where = conditions.isEmpty() ? "" : "where " + String.join(" and ", conditions) + "\n";
		return PagedQueries.jpql(entityManager, """
				select new com.regbridge.core.artifact.ArtifactListItem(
				    a.id, p.id, p.code, a.type, a.artifactCode, a.version, a.title, a.effectiveDate, a.expirationDate,
				    a.synthetic""" + (includeBody ? ", a.body, a.attributes" : "") + """
				)
				from Artifact a join a.product p
				""" + where + sort.orderBy(),
				"select count(a) from Artifact a join a.product p " + where,
				parameters, ArtifactListItem.class, pageable);
	}

	/** Artifact (with body and raw attributes) + product, one statement. */
	public Optional<ArtifactDetailRow> findDetail(UUID id) {
		return entityManager.createQuery("""
				select new com.regbridge.core.artifact.ArtifactDetailRow(
				    a.id, p.id, p.code, p.name, a.type, a.artifactCode, a.version, a.title, a.body, a.attributes,
				    a.storagePath, a.effectiveDate, a.expirationDate, a.synthetic)
				from Artifact a join a.product p
				where a.id = :id
				""", ArtifactDetailRow.class)
				.setParameter("id", id)
				.getResultStream()
				.findFirst();
	}

	/** Every version of one (product, type, code), oldest first, one statement. */
	public List<ArtifactDetail.Version> versionsOf(UUID productId, ArtifactType type, String code) {
		return entityManager.createQuery("""
				select new com.regbridge.core.artifact.ArtifactDetail$Version(
				    a.id, a.version, a.title, a.effectiveDate, a.expirationDate, a.synthetic)
				from Artifact a
				where a.product.id = :productId and a.type = :type and a.artifactCode = :code
				order by a.version, a.id
				""", ArtifactDetail.Version.class)
				.setParameter("productId", productId)
				.setParameter("type", type)
				.setParameter("code", code)
				.getResultList();
	}
}
