package com.regbridge.core.requirement;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** Who issues the rules (e.g. IRDAI; the seed uses the fictitious SYN-IRA). Read-only. */
@Entity
@Immutable
@Table(name = "regulator")
public class Regulator {

	@Id
	@Column(name = "id")
	private UUID id;

	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "jurisdiction", nullable = false)
	private String jurisdiction;

	@Column(name = "is_synthetic", nullable = false)
	private boolean synthetic;

	protected Regulator() {
	}

	public UUID getId() { return id; }
	public String getCode() { return code; }
	public String getName() { return name; }
	public String getJurisdiction() { return jurisdiction; }
	public boolean isSynthetic() { return synthetic; }
}
