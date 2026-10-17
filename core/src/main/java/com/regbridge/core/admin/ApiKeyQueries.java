package com.regbridge.core.admin;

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
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/** API keys with the names of their service account, creator and revoker: one statement per list page or detail. */
@Repository
public class ApiKeyQueries {

	/** The key states, as JPQL conditions on k (the same rules as the status column). */
	static final Map<String, String> STATUS_CONDITIONS = Map.of(
			"active", "k.revokedAt is null and (k.expiresAt is null or k.expiresAt > :now)",
			"expired", "k.revokedAt is null and k.expiresAt <= :now",
			"revoked", "k.revokedAt is not null");

	private static final String ITEM = """
			select new com.regbridge.core.admin.ApiKeyItem(
			    k.id, k.keyId, k.label, k.userId, o.displayName,
			    case when k.revokedAt is not null then 'revoked'
			         when k.expiresAt is not null and k.expiresAt <= :now then 'expired'
			         else 'active' end,
			    k.createdAt, c.displayName, k.expiresAt, k.revokedAt, r.displayName, k.synthetic)
			from ServiceApiKey k
			join UserAccount o on o.id = k.userId
			left join UserAccount c on c.id = k.createdBy
			left join UserAccount r on r.id = k.revokedBy
			""";

	private final EntityManager entityManager;

	public ApiKeyQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	public Page<ApiKeyItem> list(UUID serviceAccountId, String status, Instant now, SortOptions.Resolved sort,
			Pageable pageable) {
		List<String> conditions = new ArrayList<>();
		Map<String, Object> parameters = new HashMap<>();
		if (serviceAccountId != null) {
			conditions.add("k.userId = :serviceAccountId");
			parameters.put("serviceAccountId", serviceAccountId);
		}
		if (status != null) {
			conditions.add(STATUS_CONDITIONS.get(status));
			if (!status.equals("revoked")) {
				parameters.put("now", now);
			}
		}
		String where = conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions) + " ";
		TypedQuery<ApiKeyItem> query = entityManager.createQuery(ITEM + where + sort.orderBy(), ApiKeyItem.class)
				.setParameter("now", now);
		parameters.forEach(query::setParameter);
		List<ApiKeyItem> content = query.setFirstResult((int) pageable.getOffset())
				.setMaxResults(pageable.getPageSize())
				.getResultList();
		return PagedQueries.page(content, pageable, () -> {
			TypedQuery<Long> count = entityManager.createQuery("select count(k) from ServiceApiKey k" + where, Long.class);
			parameters.forEach(count::setParameter);
			return count.getSingleResult();
		});
	}

	public Optional<ApiKeyItem> item(UUID id, Instant now) {
		return entityManager.createQuery(ITEM + " where k.id = :id", ApiKeyItem.class)
				.setParameter("id", id).setParameter("now", now)
				.getResultStream().findFirst();
	}

	/** Keys of this account that still work (not revoked, not expired). */
	public long activeCount(UUID serviceAccountId, Instant now) {
		return entityManager.createQuery("select count(k) from ServiceApiKey k where k.userId = :userId and "
						+ STATUS_CONDITIONS.get("active"), Long.class)
				.setParameter("userId", serviceAccountId).setParameter("now", now)
				.getSingleResult();
	}

	public Optional<ServiceApiKey> findForUpdate(UUID id) {
		return Optional.ofNullable(entityManager.find(ServiceApiKey.class, id, LockModeType.PESSIMISTIC_WRITE));
	}

	public void add(ServiceApiKey key) {
		entityManager.persist(key);
		entityManager.flush();
	}
}
