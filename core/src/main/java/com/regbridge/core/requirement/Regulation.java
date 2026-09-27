package com.regbridge.core.requirement;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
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

	@Column(name = "citation", nullable = false)
	private String citation;

	@Column(name = "title", nullable = false)
	private String title;

	@Column(name = "url", nullable = false)
	private String url;

	@Column(name = "is_synthetic", nullable = false)
	private boolean synthetic;

	protected Regulation() {
	}

	public UUID getId() { return id; }
	public String getCitation() { return citation; }
	public String getTitle() { return title; }
	public String getUrl() { return url; }
	public boolean isSynthetic() { return synthetic; }
}
