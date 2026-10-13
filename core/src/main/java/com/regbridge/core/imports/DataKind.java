package com.regbridge.core.imports;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;

/**
 * Which kind of data this database holds, from the database itself: the setting regbridge.data_kind,
 * set once by the owner (ALTER DATABASE regbridge SET regbridge.data_kind = 'real'). Not set = synthetic.
 * The V7 trigger on source_document enforces the same rule, so a misconfigured app can't mix the two.
 */
@Component
public class DataKind {

	private final EntityManager entityManager;

	public DataKind(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** true if this database holds real data (documents are stored as real). */
	public boolean real() {
		Object kind = entityManager.createNativeQuery(
				"select coalesce(nullif(current_setting('regbridge.data_kind', true), ''), 'synthetic')")
				.getSingleResult();
		return switch (String.valueOf(kind)) {
			case "real" -> true;
			case "synthetic" -> false;
			default -> throw new IllegalStateException("regbridge.data_kind must be real or synthetic; got " + kind);
		};
	}
}
