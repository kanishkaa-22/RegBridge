package com.regbridge.core.user;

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

/** Accounts with credentials: lookups that lock the row for an update, and the admin list. */
@Repository
public class UserAccounts {

	private static final String ITEM = """
			select new com.regbridge.core.user.UserAdminItem(
			    u.id, u.email, u.displayName, u.role, u.active,
			    case when u.lockedUntil > :now then true else false end, u.lockedUntil, u.failedLoginCount,
			    u.mustChangePassword, u.passwordChangedAt, u.createdAt, u.synthetic)
			from UserAccount u
			""";

	private final EntityManager entityManager;

	public UserAccounts(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** Email is unique ignoring case (V1 app_user_email_uq). Row locked until the transaction ends. */
	public Optional<UserAccount> findByEmailForUpdate(String email) {
		return entityManager.createQuery("select u from UserAccount u where lower(u.email) = lower(:email)",
						UserAccount.class)
				.setParameter("email", email)
				.setLockMode(LockModeType.PESSIMISTIC_WRITE)
				.getResultStream().findFirst();
	}

	public Optional<UserAccount> findForUpdate(UUID id) {
		return Optional.ofNullable(entityManager.find(UserAccount.class, id, LockModeType.PESSIMISTIC_WRITE));
	}

	/** Whether the user is synthetic, without loading (or locking) the row. */
	public Optional<Boolean> syntheticOf(UUID id) {
		return entityManager.createQuery("select u.synthetic from UserAccount u where u.id = :id", Boolean.class)
				.setParameter("id", id).getResultStream().findFirst();
	}

	public boolean emailExists(String email) {
		return !entityManager.createQuery("select u.id from UserAccount u where lower(u.email) = lower(:email)",
						UUID.class)
				.setParameter("email", email).setMaxResults(1).getResultList().isEmpty();
	}

	/**
	 * Locks every active admin of this data kind (in id order, so two callers can't deadlock) and returns their ids.
	 * Two admins demoting each other at the same moment would otherwise both see the other one still active, and
	 * the V9 trigger alone can't see that either (each transaction sees only committed rows).
	 */
	public List<UUID> lockActiveAdmins(boolean synthetic) {
		return entityManager.createQuery("""
						select u from UserAccount u
						where u.role = com.regbridge.core.user.UserRole.admin and u.active and u.synthetic = :synthetic
						order by u.id""", UserAccount.class)
				.setParameter("synthetic", synthetic)
				.setLockMode(LockModeType.PESSIMISTIC_WRITE)
				.getResultList().stream().map(UserAccount::getId).toList();
	}

	public void add(UserAccount account) {
		entityManager.persist(account);
		entityManager.flush();
	}

	/** One page of users (filters optional): 1 statement, plus a count when the page doesn't show the total. */
	public Page<UserAdminItem> list(UserRole role, Boolean active, Instant now, SortOptions.Resolved sort,
			Pageable pageable) {
		List<String> conditions = new ArrayList<>();
		Map<String, Object> parameters = new HashMap<>();
		if (role != null) {
			conditions.add("u.role = :role");
			parameters.put("role", role);
		}
		if (active != null) {
			conditions.add("u.active = :active");
			parameters.put("active", active);
		}
		String where = conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions) + " ";
		TypedQuery<UserAdminItem> query = entityManager.createQuery(ITEM + where + sort.orderBy(), UserAdminItem.class)
				.setParameter("now", now);
		parameters.forEach(query::setParameter);
		List<UserAdminItem> content = query.setFirstResult((int) pageable.getOffset())
				.setMaxResults(pageable.getPageSize())
				.getResultList();
		return PagedQueries.page(content, pageable, () -> {
			TypedQuery<Long> count = entityManager.createQuery("select count(u) from UserAccount u" + where, Long.class);
			parameters.forEach(count::setParameter);
			return count.getSingleResult();
		});
	}

	public Optional<UserAdminItem> item(UUID id, Instant now) {
		return entityManager.createQuery(ITEM + " where u.id = :id", UserAdminItem.class)
				.setParameter("id", id).setParameter("now", now)
				.getResultStream().findFirst();
	}
}
