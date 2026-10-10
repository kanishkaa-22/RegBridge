package com.regbridge.core.mapping;

import java.time.LocalDate;
import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 422: new mappings may point to versions in force today or later, not to expired ones. */
public class ArtifactExpiredException extends ApiProblemException {

	public ArtifactExpiredException(UUID artifactId, String code, int version, LocalDate expirationDate,
			LocalDate today, UUID inForceVersionId, Integer inForceVersion) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "artifact-expired", "Artifact expired",
				inForceVersionId == null
						? "Artifact %s v%d expired on %s; no version is in force today (%s)."
								.formatted(code, version, expirationDate, today)
						: "Artifact %s v%d expired on %s; version %d is in force today (%s)."
								.formatted(code, version, expirationDate, inForceVersion, today));
		property("artifactId", artifactId);
		property("expirationDate", expirationDate);
		property("inForceVersionId", inForceVersionId);
	}
}
