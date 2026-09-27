package com.regbridge.core.mapping;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Access to mappings. Extends {@link Repository} (not JpaRepository), so there are no
 * generic save or delete methods: a mapping only changes through a decision.
 */
public interface MappingRepository extends Repository<Mapping, UUID> {

	/**
	 * Shared select for the queue DTO: one SQL statement, no N+1.
	 * The reviewer is a LEFT JOIN because pending mappings have no reviewer.
	 */
	String QUEUE_SELECT = """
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
			""";

	/**
	 * The review queue for one status.
	 * Oldest first; ties broken by highest confidence, then id, so the order is stable.
	 */
	@Query(QUEUE_SELECT + """
			where m.status = :status
			order by m.createdAt, m.confidence desc nulls last, m.id
			""")
	List<MappingQueueRow> findQueueByStatus(@Param("status") MappingStatus status);

	/** One mapping in the queue shape, e.g. to return it after a decision. */
	@Query(QUEUE_SELECT + "where m.id = :id")
	Optional<MappingQueueRow> findQueueRowById(@Param("id") UUID id);

	/**
	 * Loads a mapping and locks its row until the transaction ends (SELECT ... FOR UPDATE),
	 * so two decisions on the same mapping run one after the other, never both.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from Mapping m where m.id = :id")
	Optional<Mapping> findByIdForUpdate(@Param("id") UUID id);
}
