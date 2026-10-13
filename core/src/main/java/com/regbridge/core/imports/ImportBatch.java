package com.regbridge.core.imports;

import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.user.AppUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * An import batch (V7), loaded with a row lock to decide it. Inserted by ImportQueries (native SQL); only the
 * decision and, at confirmation, the regulation and snapshot it produced can change (V7 trigger
 * import_batch_decision_final); every other column is updatable = false.
 */
@Entity
@DynamicUpdate
@Table(name = "import_batch")
public class ImportBatch {

	@Id
	@Column(name = "id")
	private UUID id;

	@Column(name = "document_id", nullable = false, updatable = false)
	private UUID documentId;

	@Column(name = "is_new_regulation", nullable = false, updatable = false)
	private boolean newRegulation;

	// Existing regulation, or (new regulation) the one created at confirmation
	@Column(name = "regulation_id")
	private UUID regulationId;

	@Column(name = "new_regulator_id", updatable = false)
	private UUID newRegulatorId;

	@Column(name = "new_citation", updatable = false)
	private String newCitation;

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.NAMED_ENUM)
	@Column(name = "status", columnDefinition = "import_status", nullable = false)
	private ImportStatus status;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "created_by", nullable = false, updatable = false)
	private AppUser createdBy;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "reviewer_id")
	private AppUser reviewer;

	@Column(name = "reviewed_at")
	private Instant reviewedAt;

	@Column(name = "review_comment")
	private String reviewComment;

	@Column(name = "snapshot_id")
	private UUID snapshotId;

	@Column(name = "is_synthetic", nullable = false, updatable = false)
	private boolean synthetic;

	protected ImportBatch() {
	}

	/** Confirmed, rejected or cancelled; the service has checked every rule. */
	void decide(ImportStatus decision, AppUser decidedBy, Instant at, String comment) {
		if (decision == ImportStatus.pending) {
			throw new IllegalArgumentException("A decision can't be pending");
		}
		if (status != ImportStatus.pending) {
			throw new IllegalStateException("Import " + id + " is already " + status);
		}
		this.status = decision;
		this.reviewer = decidedBy;
		this.reviewedAt = at;
		this.reviewComment = comment;
	}

	/** At confirmation: the regulation (created for a new one) and the snapshot of the document. */
	void recordResult(UUID regulationId, UUID snapshotId) {
		this.regulationId = regulationId;
		this.snapshotId = snapshotId;
	}

	public UUID getId() { return id; }
	public UUID getDocumentId() { return documentId; }
	public boolean isNewRegulation() { return newRegulation; }
	public UUID getRegulationId() { return regulationId; }
	public UUID getNewRegulatorId() { return newRegulatorId; }
	public String getNewCitation() { return newCitation; }
	public ImportStatus getStatus() { return status; }
	public AppUser getCreatedBy() { return createdBy; }
	public AppUser getReviewer() { return reviewer; }
	public Instant getReviewedAt() { return reviewedAt; }
	public String getReviewComment() { return reviewComment; }
	public UUID getSnapshotId() { return snapshotId; }
	public boolean isSynthetic() { return synthetic; }
}
