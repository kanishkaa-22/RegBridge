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
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A suggested or decided link between a requirement and an artifact.
 * Immutable until the review feature adds approve / reject.
 */
@Entity
@Immutable
@Table(name = "mapping")
public class Mapping {

	@Id
	@Column(name = "id")
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "requirement_id", nullable = false)
	private Requirement requirement;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "artifact_id", nullable = false)
	private Artifact artifact;

	// Native PostgreSQL enums: bound as the enum type, not as varchar.
	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.NAMED_ENUM)
	@Column(name = "status", columnDefinition = "mapping_status", nullable = false)
	private MappingStatus status;

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.NAMED_ENUM)
	@Column(name = "origin", columnDefinition = "mapping_origin", nullable = false)
	private MappingOrigin origin;

	// numeric(4,3): BigDecimal keeps 0.870 exact.
	@Column(name = "confidence", precision = 4, scale = 3)
	private BigDecimal confidence;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "reviewer_id")
	private AppUser reviewer;

	@Column(name = "reviewed_at")
	private Instant reviewedAt;

	@Column(name = "comment")
	private String comment;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "created_by")
	private AppUser createdBy;

	@Column(name = "is_synthetic", nullable = false)
	private boolean synthetic;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Mapping() {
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
	public AppUser getCreatedBy() { return createdBy; }
	public boolean isSynthetic() { return synthetic; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
}
