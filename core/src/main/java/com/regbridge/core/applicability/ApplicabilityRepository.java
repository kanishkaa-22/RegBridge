package com.regbridge.core.applicability;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Access to applicability decisions. Extends {@link Repository} (not JpaRepository), so there are no
 * generic save or delete methods: a decision only changes through a review.
 */
public interface ApplicabilityRepository extends Repository<ApplicabilityDecision, UUID> {

	/**
	 * Loads a decision and locks its row until the transaction ends (SELECT ... FOR UPDATE), so two
	 * reviews (or two withdrawals) of the same decision run one after the other, never both.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select d from ApplicabilityDecision d where d.id = :id")
	Optional<ApplicabilityDecision> findByIdForUpdate(@Param("id") UUID id);
}
