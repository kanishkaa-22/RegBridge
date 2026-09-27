package com.regbridge.core.mapping;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Read-only access to mappings. Extends {@link Repository} (not JpaRepository),
 * so no save or delete methods exist.
 */
public interface MappingRepository extends Repository<Mapping, UUID> {

	/**
	 * The review queue for one status, in a single SQL statement (no N+1).
	 * The reviewer is a LEFT JOIN because pending mappings have no reviewer.
	 * Oldest first; ties broken by highest confidence, then id, so the order is stable.
	 */
	@Query("""
			select new com.regbridge.core.mapping.MappingQueueRow(
			    m.id, m.status, m.origin, m.confidence,
			    u.displayName, m.reviewedAt, m.comment,
			    g.citation, r.section, r.verbatimText, r.current,
			    p.code, a.type, a.artifactCode, a.version, a.title)
			from Mapping m
			join m.requirement r
			join r.regulation g
			join m.artifact a
			join a.product p
			left join m.reviewer u
			where m.status = :status
			order by m.createdAt, m.confidence desc nulls last, m.id
			""")
	List<MappingQueueRow> findQueueByStatus(@Param("status") MappingStatus status);
}
