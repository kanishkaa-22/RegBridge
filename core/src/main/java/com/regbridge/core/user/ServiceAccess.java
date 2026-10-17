package com.regbridge.core.user;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * The one place that decides whether a user may act as a service account (submit AI suggestions, read
 * training examples): the user must exist (404), be active and have role service (403). Service accounts can
 * do nothing else: ReviewerAccess refuses them.
 */
@Component
public class ServiceAccess {

	private final AppUserRepository userRepository;

	public ServiceAccess(AppUserRepository userRepository) {
		this.userRepository = userRepository;
	}

	/** For the suggestion intake. */
	public AppUser requireService(UUID userId) {
		return requireService(userId, "submit suggestions");
	}

	/** @param action what the caller wants to do, for the 403 message, e.g. "read training examples" */
	public AppUser requireService(UUID userId, String action) {
		AppUser user = userRepository.findById(userId).orElseThrow(() -> new UserNotFoundException(userId));
		if (user.getRole() != UserRole.service) {
			throw new NotAServiceAccountException(user, "User '%s' has role '%s'; only a service account can %s."
					.formatted(user.getDisplayName(), user.getRole(), action));
		}
		if (!user.isActive()) {
			throw new NotAServiceAccountException(user,
					"Service account '%s' is inactive and cannot %s.".formatted(user.getDisplayName(), action));
		}
		return user;
	}
}
