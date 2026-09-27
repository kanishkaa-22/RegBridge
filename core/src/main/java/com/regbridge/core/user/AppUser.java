package com.regbridge.core.user;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** A person who uses RegBridge (reviewer, admin). Read-only for now. */
@Entity
@Immutable
@Table(name = "app_user")
public class AppUser {

	@Id
	@Column(name = "id")
	private UUID id;

	@Column(name = "email", nullable = false)
	private String email;

	@Column(name = "display_name", nullable = false)
	private String displayName;

	@Enumerated(EnumType.STRING)
	@Column(name = "role", nullable = false)
	private UserRole role;

	@Column(name = "is_active", nullable = false)
	private boolean active;

	@Column(name = "is_synthetic", nullable = false)
	private boolean synthetic;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected AppUser() {
	}

	public UUID getId() { return id; }
	public String getEmail() { return email; }
	public String getDisplayName() { return displayName; }
	public UserRole getRole() { return role; }
	public boolean isActive() { return active; }
	public boolean isSynthetic() { return synthetic; }
	public Instant getCreatedAt() { return createdAt; }
}
