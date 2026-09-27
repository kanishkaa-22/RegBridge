package com.regbridge.core.artifact;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** An insurance product (e.g. Commercial Vehicle Package). Maps only the columns used so far. */
@Entity
@Immutable
@Table(name = "product")
public class Product {

	@Id
	@Column(name = "id")
	private UUID id;

	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "is_synthetic", nullable = false)
	private boolean synthetic;

	protected Product() {
	}

	public UUID getId() { return id; }
	public String getCode() { return code; }
	public String getName() { return name; }
	public boolean isSynthetic() { return synthetic; }
}
