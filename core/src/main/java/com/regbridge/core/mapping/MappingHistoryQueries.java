package com.regbridge.core.mapping;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.stereotype.Repository;

/**
 * Readable labels for a mapping's current state (names, citation, artifact code), one statement.
 * Requirements are immutable and artifact codes/versions never change, so joining their current rows
 * is safe; the mapping's own state comes only from the audit log.
 */
@Repository
public class MappingHistoryQueries {

	/** Labels; any of them is null if the referenced row no longer exists (or the id was null). */
	public record Labels(String createdByName, String reviewerName, String citation, String section,
			String productCode, String artifactCode, Integer artifactVersion, String modelName, String modelVersion) {
	}

	private final EntityManager entityManager;

	public MappingHistoryQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	public Labels labels(UUID createdBy, UUID reviewer, UUID requirement, UUID artifact, UUID suggestionRun) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				select (select u.display_name from app_user u where u.id = cast(:createdBy as uuid)) as created_by_name,
				       (select u.display_name from app_user u where u.id = cast(:reviewer as uuid)) as reviewer_name,
				       (select g.citation from requirement r join regulation g on g.id = r.regulation_id
				        where r.id = cast(:requirement as uuid)) as citation,
				       (select r.section from requirement r where r.id = cast(:requirement as uuid)) as section,
				       (select p.code from artifact a join product p on p.id = a.product_id
				        where a.id = cast(:artifact as uuid)) as product_code,
				       (select a.artifact_code from artifact a where a.id = cast(:artifact as uuid)) as artifact_code,
				       (select a.version from artifact a where a.id = cast(:artifact as uuid)) as artifact_version,
				       (select s.model_name from suggestion_run s where s.id = cast(:run as uuid)) as model_name,
				       (select s.model_version from suggestion_run s where s.id = cast(:run as uuid)) as model_version
				""")
				.unwrap(NativeQuery.class)
				.addScalar("created_by_name", StandardBasicTypes.STRING)
				.addScalar("reviewer_name", StandardBasicTypes.STRING)
				.addScalar("citation", StandardBasicTypes.STRING)
				.addScalar("section", StandardBasicTypes.STRING)
				.addScalar("product_code", StandardBasicTypes.STRING)
				.addScalar("artifact_code", StandardBasicTypes.STRING)
				.addScalar("artifact_version", StandardBasicTypes.INTEGER)
				.addScalar("model_name", StandardBasicTypes.STRING)
				.addScalar("model_version", StandardBasicTypes.STRING);
		// Typed binding, so a null id is still sent as a uuid parameter.
		query.setParameter("createdBy", createdBy, StandardBasicTypes.UUID);
		query.setParameter("reviewer", reviewer, StandardBasicTypes.UUID);
		query.setParameter("requirement", requirement, StandardBasicTypes.UUID);
		query.setParameter("artifact", artifact, StandardBasicTypes.UUID);
		query.setParameter("run", suggestionRun, StandardBasicTypes.UUID);
		Object[] row = (Object[]) query.getSingleResult();
		return new Labels((String) row[0], (String) row[1], (String) row[2], (String) row[3], (String) row[4],
				(String) row[5], (Integer) row[6], (String) row[7], (String) row[8]);
	}
}
