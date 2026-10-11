package com.regbridge.core.applicability;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.artifact.Product;
import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/** Lookups, inserts and lists for applicability decisions. Every list or detail is 1 statement (+1 count). */
@Repository
public class ApplicabilityQueries {

	/**
	 * The DTO select: one statement, no N+1. The withdrawal is an entity join on supersedes_id; the
	 * V5 unique index applicability_one_withdrawal allows at most one non-rejected withdrawal per
	 * decision, so this join never duplicates a row.
	 */
	static final String FROM = """
			from ApplicabilityDecision d
			join d.requirement r
			join r.regulation g
			join d.product p
			join d.createdBy c
			left join d.reviewer u
			left join ApplicabilityDecision w on w.supersedesId = d.id and w.status <> :rejected
			""";

	static final String SELECT = """
			select new com.regbridge.core.applicability.ApplicabilityRow(
			    d.id, d.kind, d.status, r.id, g.citation, r.section, r.current, p.id, p.code, d.reason,
			    c.id, c.displayName, d.createdAt, u.id, u.displayName, d.reviewedAt, d.reviewComment,
			    d.supersedesId, w.id, w.status, d.synthetic, d.carriedForwardFrom)
			""" + FROM;

	/** Optional list filters. active: see {@link ApplicabilityItem#active()}. */
	public record Filter(UUID requirementId, UUID productId, ApplicabilityStatus status, ApplicabilityKind kind,
			Boolean active) {
	}

	private final EntityManager entityManager;

	public ApplicabilityQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	public Optional<Product> findProduct(UUID id) {
		return Optional.ofNullable(entityManager.find(Product.class, id));
	}

	/**
	 * Waits for the same per-pair lock the V5 insert trigger takes (pg_advisory_xact_lock on
	 * "requirement_id/product_id", held until commit or rollback). Taking it before the
	 * "already active?" check makes check-then-insert safe: a second proposal for the same pair
	 * waits here and then sees the first one. Bounded by the transaction's lock_timeout.
	 */
	public void lockPair(UUID requirementId, UUID productId) {
		entityManager.createNativeQuery("""
				select 1 from (select pg_advisory_xact_lock(hashtextextended(cast(:key as text), 0))) locked
				""")
				.setParameter("key", requirementId + "/" + productId)
				.getSingleResult();
	}

	/** The active not_applicable decision for a pair (pending, or confirmed and not withdrawn), if any. */
	public Optional<ApplicabilityDecision> activeForPair(UUID requirementId, UUID productId) {
		return entityManager.createQuery("""
				select d from ApplicabilityDecision d
				where d.requirement.id = :requirementId and d.product.id = :productId
				  and d.kind = :notApplicable and d.status <> :rejected
				  and not exists (select 1 from ApplicabilityDecision w
				                  where w.supersedesId = d.id and w.status = :confirmed)
				""", ApplicabilityDecision.class)
				.setParameter("requirementId", requirementId)
				.setParameter("productId", productId)
				.setParameter("notApplicable", ApplicabilityKind.not_applicable)
				.setParameter("rejected", ApplicabilityStatus.rejected)
				.setParameter("confirmed", ApplicabilityStatus.confirmed)
				.getResultStream()
				.findFirst();
	}

	/** The pending or confirmed withdrawal of a decision, if any (at most one: V5 unique index). */
	public Optional<ApplicabilityDecision> openWithdrawalOf(UUID decisionId) {
		return entityManager.createQuery("""
				select w from ApplicabilityDecision w where w.supersedesId = :id and w.status <> :rejected
				""", ApplicabilityDecision.class)
				.setParameter("id", decisionId)
				.setParameter("rejected", ApplicabilityStatus.rejected)
				.getResultStream()
				.findFirst();
	}

	/** Inserts a pending record and returns its id. The V5 triggers check it again and audit it. */
	public UUID insert(UUID requirementId, UUID productId, ApplicabilityKind kind, UUID supersedesId, String reason,
			UUID createdBy, boolean synthetic, UUID carriedForwardFrom) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				insert into applicability_decision
				    (requirement_id, product_id, kind, supersedes_id, reason, status, created_by, is_synthetic,
				     carried_forward_from)
				values (:requirementId, :productId, cast(:kind as applicability_kind), :supersedesId,
				        :reason, 'pending', :createdBy, :synthetic, :carriedForwardFrom)
				returning id
				""", UUID.class)
				.unwrap(NativeQuery.class);
		query.setParameter("requirementId", requirementId);
		query.setParameter("productId", productId);
		query.setParameter("kind", kind.name());
		query.setParameter("supersedesId", supersedesId, StandardBasicTypes.UUID);   // typed, also when null
		query.setParameter("reason", reason);
		query.setParameter("createdBy", createdBy);
		query.setParameter("synthetic", synthetic);
		query.setParameter("carriedForwardFrom", carriedForwardFrom, StandardBasicTypes.UUID);
		return (UUID) query.getSingleResult();
	}

	/** One record in the DTO shape. */
	public Optional<ApplicabilityRow> byId(UUID id) {
		return entityManager.createQuery(SELECT + "where d.id = :id", ApplicabilityRow.class)
				.setParameter("id", id)
				.setParameter("rejected", ApplicabilityStatus.rejected)
				.getResultStream()
				.findFirst();
	}

	/** One page of records. */
	public Page<ApplicabilityRow> list(Filter filter, SortOptions.Resolved sort, Pageable pageable) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("rejected", ApplicabilityStatus.rejected);
		String where = where(filter, parameters);
		return PagedQueries.jpql(entityManager, SELECT + where + sort.orderBy(),
				"select count(d) " + FROM + where, parameters, ApplicabilityRow.class, pageable);
	}

	private static String where(Filter filter, Map<String, Object> parameters) {
		StringBuilder where = new StringBuilder("where true\n");
		if (filter.requirementId() != null) {
			where.append("and r.id = :requirementId\n");
			parameters.put("requirementId", filter.requirementId());
		}
		if (filter.productId() != null) {
			where.append("and p.id = :productId\n");
			parameters.put("productId", filter.productId());
		}
		if (filter.status() != null) {
			where.append("and d.status = :status\n");
			parameters.put("status", filter.status());
		}
		if (filter.kind() != null) {
			where.append("and d.kind = :kind\n");
			parameters.put("kind", filter.kind());
		}
		if (filter.active() != null) {
			// w is the non-rejected withdrawal (pending or confirmed) or null; see ApplicabilityItem.active
			parameters.put("notApplicable", ApplicabilityKind.not_applicable);
			parameters.put("confirmed", ApplicabilityStatus.confirmed);
			String active = "(d.kind = :notApplicable and r.current = true and d.status <> :rejected"
					+ " and (w.id is null or w.status <> :confirmed))";
			where.append(filter.active() ? "and " + active + "\n" : "and not " + active + "\n");
		}
		return where.toString();
	}
}
