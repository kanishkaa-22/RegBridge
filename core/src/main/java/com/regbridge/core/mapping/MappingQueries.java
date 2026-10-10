package com.regbridge.core.mapping;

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
		return PagedQueries.jpql(entityManager,
				MappingRepository.QUEUE_SELECT + "where m.status = :status\n" + sort.orderBy(),
				"select count(m) from Mapping m where m.status = :status",
				Map.of("status", status), MappingQueueRow.class, pageable);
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
