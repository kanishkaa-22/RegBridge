package com.regbridge.core.suggestion;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * One submission of AI suggestions (V8), read-only in Java: inserted and counted by SuggestionQueries
 * (native SQL). Mapped so JPQL can join it, e.g. to show a suggestion's model in the review queue.
 */
@Entity
@Immutable
@Table(name = "suggestion_run")
public class SuggestionRun {

	@Id
	@Column(name = "id")
	private UUID id;

	@Column(name = "created_by")
	private UUID createdBy;

	@Column(name = "model_name")
	private String modelName;

	@Column(name = "model_version")
	private String modelVersion;

	@Column(name = "is_synthetic")
	private boolean synthetic;

	@Column(name = "created_at")
	private Instant createdAt;

	protected SuggestionRun() {
	}

	public UUID getId() { return id; }
	public UUID getCreatedBy() { return createdBy; }
	public String getModelName() { return modelName; }
	public String getModelVersion() { return modelVersion; }
	public boolean isSynthetic() { return synthetic; }
	public Instant getCreatedAt() { return createdAt; }
}
