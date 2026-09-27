package com.regbridge.core.artifact;

import java.time.LocalDate;
import java.util.UUID;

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
 * A form, rule, rate table or guideline, per product and version. Read-only for now.
 * Not mapped yet: body, attributes (jsonb), storage_path, and the generated validity column.
 */
@Entity
@Immutable
@Table(name = "artifact")
public class Artifact {

	@Id
	@Column(name = "id")
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "product_id", nullable = false)
	private Product product;

	// Native PostgreSQL enum: bound as the enum type, not as varchar.
	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.NAMED_ENUM)
	@Column(name = "type", columnDefinition = "artifact_type", nullable = false)
	private ArtifactType type;

	@Column(name = "artifact_code", nullable = false)
	private String artifactCode;

	@Column(name = "version", nullable = false)
	private int version;

	@Column(name = "title", nullable = false)
	private String title;

	@Column(name = "effective_date", nullable = false)
	private LocalDate effectiveDate;

	@Column(name = "expiration_date")
	private LocalDate expirationDate;

	@Column(name = "is_synthetic", nullable = false)
	private boolean synthetic;

	protected Artifact() {
	}

	public UUID getId() { return id; }
	public Product getProduct() { return product; }
	public ArtifactType getType() { return type; }
	public String getArtifactCode() { return artifactCode; }
	public int getVersion() { return version; }
	public String getTitle() { return title; }
	public LocalDate getEffectiveDate() { return effectiveDate; }
	public LocalDate getExpirationDate() { return expirationDate; }
	public boolean isSynthetic() { return synthetic; }
}
