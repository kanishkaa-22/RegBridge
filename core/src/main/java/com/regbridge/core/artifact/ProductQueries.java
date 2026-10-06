package com.regbridge.core.artifact;

import java.util.EnumMap;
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

/** Read-only product queries. */
@Repository
public class ProductQueries {

	private final EntityManager entityManager;

	public ProductQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** One page of products: 1 statement, plus a count when the page doesn't show the total. */
	public Page<ProductListItem> list(SortOptions.Resolved sort, Pageable pageable) {
		return PagedQueries.jpql(entityManager, """
				select new com.regbridge.core.artifact.ProductListItem(
				    p.id, p.code, p.name, p.lineOfBusiness, p.jurisdiction, p.synthetic)
				from Product p
				""" + sort.orderBy(),
				"select count(p) from Product p",
				Map.of(), ProductListItem.class, pageable);
	}

	/**
	 * Product + number of its in-force policies, one statement. Native SQL: policies have no
	 * entity (the API doesn't expose customer policies, only this count).
	 */
	public Optional<ProductDetailRow> findDetail(UUID id) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				select p.id as id, p.code as code, p.name as name, p.line_of_business as line_of_business,
				       p.jurisdiction as jurisdiction, p.is_synthetic as is_synthetic,
				       (select count(*) from in_force_policy f
				        where f.product_id = p.id and f.status = 'in_force') as in_force_policies
				from product p
				where p.id = :id
				""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("code", StandardBasicTypes.STRING)
				.addScalar("name", StandardBasicTypes.STRING)
				.addScalar("line_of_business", StandardBasicTypes.STRING)
				.addScalar("jurisdiction", StandardBasicTypes.STRING)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN)
				.addScalar("in_force_policies", StandardBasicTypes.LONG);
		query.setParameter("id", id);
		return query.getResultList().stream()
				.map(row -> (Object[]) row)
				.map(row -> new ProductDetailRow((UUID) row[0], (String) row[1], (String) row[2], (String) row[3],
						(String) row[4], (Boolean) row[5], (Long) row[6]))
				.findFirst();
	}

	/** Artifact rows (all versions) per type, one statement; types without artifacts get 0. */
	public Map<ArtifactType, Long> artifactCounts(UUID productId) {
		Map<ArtifactType, Long> counts = new EnumMap<>(ArtifactType.class);
		for (ArtifactType type : ArtifactType.values()) {
			counts.put(type, 0L);
		}
		List<Object[]> rows = entityManager.createQuery("""
				select a.type, count(a) from Artifact a
				where a.product.id = :productId
				group by a.type
				""", Object[].class)
				.setParameter("productId", productId)
				.getResultList();
		rows.forEach(row -> counts.put((ArtifactType) row[0], (Long) row[1]));
		return counts;
	}
}
