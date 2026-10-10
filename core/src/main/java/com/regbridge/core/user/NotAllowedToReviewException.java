package com.regbridge.core.user;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 403: the user exists but may not decide this mapping. */
public class NotAllowedToReviewException extends ApiProblemException {

	private NotAllowedToReviewException(AppUser user, String detail) {
		super(HttpStatus.FORBIDDEN, "not-allowed-to-review", "Not allowed to review", detail);
		property("userId", user.getId());
	}

	public static NotAllowedToReviewException inactive(AppUser user) {
		return new NotAllowedToReviewException(user,
				"User '%s' is inactive and cannot decide or create mappings.".formatted(user.getDisplayName()));
	}

	public static NotAllowedToReviewException wrongRole(AppUser user) {
		return new NotAllowedToReviewException(user,
				"User '%s' has role '%s'; only reviewer or admin can decide or create mappings."
						.formatted(user.getDisplayName(), user.getRole()));
	}

	public static NotAllowedToReviewException syntheticUserCreatingRealMapping(AppUser user) {
		return new NotAllowedToReviewException(user,
				"User '%s' is synthetic test data and cannot create a real mapping."
						.formatted(user.getDisplayName()));
	}

	public static NotAllowedToReviewException syntheticUserOnRealMapping(AppUser user) {
		return new NotAllowedToReviewException(user,
				"User '%s' is synthetic test data and cannot decide a real mapping."
						.formatted(user.getDisplayName()));
	}
}
