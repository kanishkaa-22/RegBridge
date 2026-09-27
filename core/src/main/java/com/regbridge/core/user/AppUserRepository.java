package com.regbridge.core.user;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/** Read-only access to users (no save or delete methods). */
public interface AppUserRepository extends Repository<AppUser, UUID> {

	Optional<AppUser> findById(UUID id);
}
