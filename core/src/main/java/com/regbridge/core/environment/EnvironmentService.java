package com.regbridge.core.environment;

import com.regbridge.core.imports.DataKind;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which environment this instance is. The data kind comes from the database (DataKind), so a badge can't say
 * SYNTHETIC on a real database because of a wrong setting; the start-up guard (EnvironmentGuard) refuses such a
 * mismatch anyway. 1 statement for an anonymous caller, 2 for a person (the reviewer count).
 */
@Service
@Transactional(readOnly = true)
public class EnvironmentService {

	/** Maker-checker needs two different people who can review. */
	static final int REVIEWERS_FOR_MAKER_CHECKER = 2;

	private final DataKind dataKind;
	private final EntityManager entityManager;
	private final String otherUrl;

	public EnvironmentService(DataKind dataKind, EntityManager entityManager,
			@Value("${regbridge.environment.other-url:}") String otherUrl) {
		this.dataKind = dataKind;
		this.entityManager = entityManager;
		this.otherUrl = otherUrl == null || otherUrl.isBlank() ? null : otherUrl.strip();
	}

	/** @param person whether the caller is a logged-in person (only people see singleOperator) */
	public AppEnvironment environment(boolean person) {
		EnvironmentKind kind = dataKind.real() ? EnvironmentKind.real : EnvironmentKind.synthetic;
		Boolean singleOperator = person ? activeReviewers() < REVIEWERS_FOR_MAKER_CHECKER : null;
		return new AppEnvironment(kind, otherUrl, singleOperator, kind == EnvironmentKind.synthetic);
	}

	/** Active people who may review (reviewer or admin; never a service account). */
	long activeReviewers() {
		return ((Number) entityManager.createNativeQuery(
				"select count(*) from app_user where is_active and role in ('reviewer', 'admin')")
				.getSingleResult()).longValue();
	}
}
