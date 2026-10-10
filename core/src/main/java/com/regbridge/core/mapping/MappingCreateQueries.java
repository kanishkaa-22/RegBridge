package com.regbridge.core.mapping;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.artifact.Artifact;
import com.regbridge.core.requirement.Requirement;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

/** Lookups and the insert for creating a manual mapping. */
@Repository
public class MappingCreateQueries {

	private final EntityManager entityManager;

	public MappingCreateQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	public Optional<Requirement> findRequirement(UUID id) {
		return Optional.ofNullable(entityManager.find(Requirement.class, id));
	}

	public Optional<Artifact> findArtifact(UUID id) {
		return Optional.ofNullable(entityManager.find(Artifact.class, id));
	}

	/** The current version in the supersedes chain that starts at this requirement (error path only). */
	public Optional<UUID> currentVersionOf(UUID requirementId) {
		List<?> ids = entityManager.createNativeQuery("""
				with recursive newer as (
				    select id, is_current, 0 as step from requirement where id = :id
				    union all
				    select n.id, n.is_current, w.step + 1
				    from requirement n join newer w on n.supersedes_id = w.id
				    where w.step < 1000
				)
				select id from newer where is_current limit 1
				""", UUID.class)
				.setParameter("id", requirementId)
				.getResultList();
		return ids.stream().map(UUID.class::cast).findFirst();
	}

	/** The version of the same (product, type, code) in force on a day (error path only). */
	public Optional<Artifact> versionInForce(Artifact artifact, LocalDate day) {
		return entityManager.createQuery("""
				select a from Artifact a
				where a.product = :product and a.type = :type and a.artifactCode = :code
				  and a.effectiveDate <= :day and (a.expirationDate is null or a.expirationDate > :day)
				""", Artifact.class)
				.setParameter("product", artifact.getProduct())
				.setParameter("type", artifact.getType())
				.setParameter("code", artifact.getArtifactCode())
				.setParameter("day", day)
				.getResultStream()
				.findFirst();
	}

	/**
	 * Inserts a pending manual mapping, unless the pair already has one. ON CONFLICT DO NOTHING lets
	 * the database decide atomically (no check-then-insert race), and keeps the transaction usable,
	 * so the caller can still build a 409. The audit trigger fires only for a row actually inserted.
	 *
	 * @return the new id, or empty if the pair already had a mapping
	 */
	public Optional<UUID> insertManual(UUID requirementId, UUID artifactId, UUID createdBy, String note,
			boolean synthetic) {
		List<?> ids = entityManager.createNativeQuery("""
				insert into mapping (requirement_id, artifact_id, status, origin, created_by, note, is_synthetic)
				values (:requirementId, :artifactId, 'pending', 'manual', :createdBy, cast(:note as text), :synthetic)
				on conflict (requirement_id, artifact_id) do nothing
				returning id
				""", UUID.class)
				.setParameter("requirementId", requirementId)
				.setParameter("artifactId", artifactId)
				.setParameter("createdBy", createdBy)
				.setParameter("note", note)
				.setParameter("synthetic", synthetic)
				.getResultList();
		return ids.stream().map(UUID.class::cast).findFirst();
	}

	/** The mapping that already exists for a pair. */
	public Optional<Mapping> findByPair(UUID requirementId, UUID artifactId) {
		return entityManager.createQuery("""
				select m from Mapping m where m.requirement.id = :requirementId and m.artifact.id = :artifactId
				""", Mapping.class)
				.setParameter("requirementId", requirementId)
				.setParameter("artifactId", artifactId)
				.getResultStream()
				.findFirst();
	}
}
