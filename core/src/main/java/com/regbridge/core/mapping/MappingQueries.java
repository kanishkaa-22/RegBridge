package com.regbridge.core.mapping;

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
 * Read-only mapping lists, built on the shared queue select (one SQL statement per list,
 * plus a count for pages; no N+1).
 */
@Repository
public class MappingQueries {

	private final EntityManager entityManager;

	public MappingQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** One page of the review queue for a status. */
	public Page<MappingQueueRow> queue(MappingStatus status, SortOptions.Resolved sort, Pageable pageable) {
		return queue(status, null, sort, pageable);
	}

	/**
	 * One page of the review queue for a status, optionally only mappings with a flag that starts with flagPrefix
	 * (e.g. "audit" for the AI's audit sample). The prefix is matched literally: LIKE wildcards in it are escaped.
	 */
	public Page<MappingQueueRow> queue(MappingStatus status, String flagPrefix, SortOptions.Resolved sort,
			Pageable pageable) {
		String where = "where m.status = :status\n";
		Map<String, Object> parameters = new HashMap<>(Map.of("status", status));
		if (flagPrefix != null) {
			// unnest over another entity's column must be a lateral join (Hibernate 7 set-returning function)
			where += "and exists (select 1 from Mapping x join lateral unnest(x.flags) f where x.id = m.id\n"
					+ "    and cast(f as String) like :flagPrefix escape '!')\n";
			parameters.put("flagPrefix", likePrefix(flagPrefix));
		}
		return PagedQueries.jpql(entityManager, MappingRepository.QUEUE_SELECT + where + sort.orderBy(),
				"select count(m) from Mapping m " + where, parameters, MappingQueueRow.class, pageable);
	}

	/** "50%_off!" -> "50!%!_off!!%": the text matched literally, followed by anything. */
	static String likePrefix(String prefix) {
		return prefix.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
	}

	/** One mapping in the queue shape. */
	public Optional<MappingQueueRow> byId(UUID id) {
		return entityManager.createQuery(MappingRepository.QUEUE_SELECT + "where m.id = :id", MappingQueueRow.class)
				.setParameter("id", id)
				.getResultStream()
				.findFirst();
	}

	/** Every mapping that points to one requirement, in queue order. */
	public List<MappingQueueRow> forRequirement(UUID requirementId) {
		return entityManager.createQuery(MappingRepository.QUEUE_SELECT + """
				where r.id = :requirementId
				order by m.createdAt, m.confidence desc nulls last, m.id
				""", MappingQueueRow.class)
				.setParameter("requirementId", requirementId)
				.getResultList();
	}

	/** Every mapping that points to one artifact (this version only), in queue order. */
	public List<MappingQueueRow> forArtifact(UUID artifactId) {
		return entityManager.createQuery(MappingRepository.QUEUE_SELECT + """
				where a.id = :artifactId
				order by m.createdAt, m.confidence desc nulls last, m.id
				""", MappingQueueRow.class)
				.setParameter("artifactId", artifactId)
				.getResultList();
	}
}
