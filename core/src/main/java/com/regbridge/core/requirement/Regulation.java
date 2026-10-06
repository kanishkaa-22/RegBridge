package com.regbridge.core.requirement;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** A regulation or circular (parent of requirements). Maps only the columns used so far. */
@Entity
@Immutable
@Table(name = "regulation")
public class Regulation {

	@Id
	@Column(name = "id")
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "regulator_id", nullable = false)
	private Regulator regulator;

	@Column(name = "citation", nullable = false)
	private String citation;

	@Column(name = "title", nullable = false)
	private String title;

	// Free text in V1: 'regulations', 'master_circular', 'circular', 'guidelines', 'act'
	@Column(name = "doc_type")
	private String docType;

	@Column(name = "published_date")
	private LocalDate publishedDate;

	@Column(name = "effective_date")
	private LocalDate effectiveDate;

	@Column(name = "repealed_date")
	private LocalDate repealedDate;

	@Column(name = "url", nullable = false)
	private String url;

	@Column(name = "is_synthetic", nullable = false)
	private boolean synthetic;

	protected Regulation() {
	}

	public UUID getId() { return id; }
	public Regulator getRegulator() { return regulator; }
	public String getCitation() { return citation; }
	public String getTitle() { return title; }
	public String getDocType() { return docType; }
	public LocalDate getPublishedDate() { return publishedDate; }
	public LocalDate getEffectiveDate() { return effectiveDate; }
	public LocalDate getRepealedDate() { return repealedDate; }
	public String getUrl() { return url; }
	public boolean isSynthetic() { return synthetic; }
}
