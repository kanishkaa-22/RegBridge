package com.regbridge.core.mapping;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.artifact.Artifact;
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
 * A suggested or decided link between a requirement and an artifact.
 * Only the decision can change (status, reviewer, reviewed_at, comment): every other column
 * is updatable = false, and @DynamicUpdate puts only changed columns in the UPDATE.
 * The database (V2 trigger) additionally makes a decision final.
 */
@Entity
@DynamicUpdate
@Table(name = "mapping")
public class Mapping {

	@Id
	@Column(name = "id")
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "requirement_id", nullable = false, updatable = false)
	private Requirement requirement;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "artifact_id", nullable = false, updatable = false)
	private Artifact artifact;

	// Native PostgreSQL enums: bound as the enum type, not as varchar.
	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.NAMED_ENUM)
	@Column(name = "status", columnDefinition = "mapping_status", nullable = false)
	private MappingStatus status;

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.NAMED_ENUM)
	@Column(name = "origin", columnDefinition = "mapping_origin", nullable = false, updatable = false)
	private MappingOrigin origin;

	// numeric(4,3): BigDecimal keeps 0.870 exact.
	@Column(name = "confidence", precision = 4, scale = 3, updatable = false)
	private BigDecimal confidence;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "reviewer_id")
	private AppUser reviewer;

	@Column(name = "reviewed_at")
	private Instant reviewedAt;

	@Column(name = "comment")
	private String comment;

	/** Visible seconds between opening the detail page and deciding (browser-reported; null if not timed). V10. */
	@Column(name = "review_seconds")
	private Integer reviewSeconds;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "created_by", updatable = false)
	private AppUser createdBy;

	// The creator's note on a manual mapping (V3). Fixed after insert (V3 trigger mapping_note_fixed).
	@Column(name = "note", updatable = false)
	private String note;

	// The approved mapping this one was carried forward from (V6). Fixed after insert (V6 trigger).
	@Column(name = "carried_forward_from", updatable = false)
	private UUID carriedForwardFrom;

	// AI suggestions (V8): the run that submitted it, the AI's rationale and optional flags; fixed after insert
	@Column(name = "suggestion_run_id", updatable = false)
	private UUID suggestionRunId;

	@Column(name = "rationale", updatable = false)
	private String rationale;

	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "flags", columnDefinition = "text[]", updatable = false)
	private String[] flags;

	@Column(name = "is_synthetic", nullable = false, updatable = false)
	private boolean synthetic;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	// Set by the mapping_updated_at trigger, never by Java.
	@Column(name = "updated_at", nullable = false, updatable = false)
	private Instant updatedAt;

	protected Mapping() {
	}

	/**
	 * Records a human decision. The service checks all rules first and reports them as
	 * friendly errors; these checks are the last line in Java before the database's own.
	 */
	void decide(MappingStatus decision, AppUser reviewer, Instant reviewedAt, String comment, Integer reviewSeconds) {
		if (decision == MappingStatus.pending) {
			throw new IllegalArgumentException("A decision must be approved or rejected");
		}
		if (status != MappingStatus.pending) {
			throw new IllegalStateException("Mapping " + id + " is already " + status);
		}
		this.status = decision;
		this.reviewer = reviewer;
		this.reviewedAt = reviewedAt;
		this.comment = comment;
		this.reviewSeconds = reviewSeconds;
	}

	public UUID getId() { return id; }
	public Requirement getRequirement() { return requirement; }
	public Artifact getArtifact() { return artifact; }
	public MappingStatus getStatus() { return status; }
	public MappingOrigin getOrigin() { return origin; }
	public BigDecimal getConfidence() { return confidence; }
	public AppUser getReviewer() { return reviewer; }
	public Instant getReviewedAt() { return reviewedAt; }
	public String getComment() { return comment; }
	public Integer getReviewSeconds() { return reviewSeconds; }
	public AppUser getCreatedBy() { return createdBy; }
	public String getNote() { return note; }
	public UUID getCarriedForwardFrom() { return carriedForwardFrom; }
	public UUID getSuggestionRunId() { return suggestionRunId; }
	public String getRationale() { return rationale; }
	public String[] getFlags() { return flags; }
	public boolean isSynthetic() { return synthetic; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
}
