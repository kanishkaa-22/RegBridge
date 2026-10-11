package com.regbridge.core.applicability;

import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.artifact.Product;
import com.regbridge.core.requirement.Requirement;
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
 * A reviewer's statement that a requirement (one version) does not apply to a product, or the
 * withdrawal of such a statement. Inserted by {@link ApplicabilityQueries} (native SQL); only the
 * decision can change afterwards (status, reviewer, reviewed_at, review_comment): every other column
 * is updatable = false, and @DynamicUpdate puts only changed columns in the UPDATE.
 * The database (V5 trigger applicability_decision_final) additionally makes a decision final.
 */
@Entity
@DynamicUpdate
@Table(name = "applicability_decision")
public class ApplicabilityDecision {

	@Id
	@Column(name = "id")
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "requirement_id", nullable = false, updatable = false)
	private Requirement requirement;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "product_id", nullable = false, updatable = false)
	private Product product;

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.NAMED_ENUM)
	@Column(name = "kind", columnDefinition = "applicability_kind", nullable = false, updatable = false)
	private ApplicabilityKind kind;

	// The confirmed not_applicable decision a withdrawal withdraws; null for not_applicable.
	@Column(name = "supersedes_id", updatable = false)
	private UUID supersedesId;

	// The confirmed decision on older wording that this one was carried forward from (V6); null otherwise.
	@Column(name = "carried_forward_from", updatable = false)
	private UUID carriedForwardFrom;

	@Column(name = "reason", nullable = false, updatable = false)
	private String reason;

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.NAMED_ENUM)
	@Column(name = "status", columnDefinition = "applicability_status", nullable = false)
	private ApplicabilityStatus status;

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

	@Column(name = "is_synthetic", nullable = false, updatable = false)
	private boolean synthetic;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	// Set by the applicability_updated_at trigger, never by Java.
	@Column(name = "updated_at", nullable = false, updatable = false)
	private Instant updatedAt;

	protected ApplicabilityDecision() {
	}

	/**
	 * Records a human decision. The service checks all rules first and reports them as friendly
	 * errors; these checks are the last line in Java before the database's own.
	 */
	void decide(ApplicabilityStatus decision, AppUser reviewer, Instant reviewedAt, String comment) {
		if (decision == ApplicabilityStatus.pending) {
			throw new IllegalArgumentException("A decision must be confirmed or rejected");
		}
		if (status != ApplicabilityStatus.pending) {
			throw new IllegalStateException("Applicability decision " + id + " is already " + status);
		}
		this.status = decision;
		this.reviewer = reviewer;
		this.reviewedAt = reviewedAt;
		this.reviewComment = comment;
	}

	public UUID getId() { return id; }
	public Requirement getRequirement() { return requirement; }
	public Product getProduct() { return product; }
	public ApplicabilityKind getKind() { return kind; }
	public UUID getSupersedesId() { return supersedesId; }
	public UUID getCarriedForwardFrom() { return carriedForwardFrom; }
	public String getReason() { return reason; }
	public ApplicabilityStatus getStatus() { return status; }
	public AppUser getCreatedBy() { return createdBy; }
	public AppUser getReviewer() { return reviewer; }
	public Instant getReviewedAt() { return reviewedAt; }
	public String getReviewComment() { return reviewComment; }
	public boolean isSynthetic() { return synthetic; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
}
