package com.regbridge.core.requirement;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One obligation, stored word for word. The database forbids changing the text, so this
 * entity is immutable. Generated columns (text_md5, search_tsv) are deliberately not mapped.
 */
@Entity
@Immutable
@Table(name = "requirement")
public class Requirement {

	@Id
	@Column(name = "id")
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "regulation_id", nullable = false)
	private Regulation regulation;

	@Column(name = "section", nullable = false)
	private String section;

	@Column(name = "verbatim_text", nullable = false)
	private String verbatimText;

	/** The words printed around the text that it needs (V15): jsonb, read with ContextPiece.parse; null for none. */
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "context")
	private String context;

	@Column(name = "source", nullable = false)
	private String source;

	@Column(name = "url", nullable = false)
	private String url;

	@Column(name = "retrieval_date", nullable = false)
	private Instant retrievalDate;

	// The older version this row replaces (null for a first version). Unique in V1.
	@Column(name = "supersedes_id")
	private UUID supersedesId;

	@Column(name = "is_current", nullable = false)
	private boolean current;

	@Column(name = "is_synthetic", nullable = false)
	private boolean synthetic;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected Requirement() {
	}

	public UUID getId() { return id; }
	public Regulation getRegulation() { return regulation; }
	public String getSection() { return section; }
	public String getVerbatimText() { return verbatimText; }
	public String getContext() { return context; }
	public String getSource() { return source; }
	public String getUrl() { return url; }
	public Instant getRetrievalDate() { return retrievalDate; }
	public UUID getSupersedesId() { return supersedesId; }
	public boolean isCurrent() { return current; }
	public boolean isSynthetic() { return synthetic; }
	public Instant getCreatedAt() { return createdAt; }
}
