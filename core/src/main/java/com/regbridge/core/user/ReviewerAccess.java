package com.regbridge.core.user;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * The one place that decides whether a user may act as a reviewer (decide or create mappings):
 * the user must exist (404), be active and have role reviewer or admin (403).
 */
@Component
public class ReviewerAccess {

	private final AppUserRepository userRepository;

	public ReviewerAccess(AppUserRepository userRepository) {
		this.userRepository = userRepository;
	}

	public AppUser requireReviewer(UUID userId) {
		AppUser user = userRepository.findById(userId).orElseThrow(() -> new UserNotFoundException(userId));
		if (!user.isActive()) {
			throw NotAllowedToReviewException.inactive(user);
		}
		if (user.getRole() != UserRole.reviewer && user.getRole() != UserRole.admin) {
			throw NotAllowedToReviewException.wrongRole(user);
		}
		return user;
	}
}
