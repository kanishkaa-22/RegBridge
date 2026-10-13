package com.regbridge.core.user;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * The one place that decides whether a user may submit AI suggestions: the user must exist (404), be
 * active and have role service (403). Service accounts can do nothing else: ReviewerAccess refuses them.
 */
@Component
public class ServiceAccess {

	private final AppUserRepository userRepository;

	public ServiceAccess(AppUserRepository userRepository) {
		this.userRepository = userRepository;
	}

	public AppUser requireService(UUID userId) {
		AppUser user = userRepository.findById(userId).orElseThrow(() -> new UserNotFoundException(userId));
		if (user.getRole() != UserRole.service) {
			throw new NotAServiceAccountException(user, "User '%s' has role '%s'; only a service account can submit suggestions."
					.formatted(user.getDisplayName(), user.getRole()));
		}
		if (!user.isActive()) {
			throw new NotAServiceAccountException(user,
					"Service account '%s' is inactive and cannot submit suggestions.".formatted(user.getDisplayName()));
		}
		return user;
	}
}
