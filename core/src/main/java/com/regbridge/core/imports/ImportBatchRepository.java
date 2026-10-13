package com.regbridge.core.imports;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Import batches change only through a decision; no generic save or delete. */
public interface ImportBatchRepository extends Repository<ImportBatch, UUID> {

	/** Loads a batch and locks its row (SELECT ... FOR UPDATE): two decisions on one batch run one after the other. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from ImportBatch b where b.id = :id")
	Optional<ImportBatch> findByIdForUpdate(@Param("id") UUID id);
}
