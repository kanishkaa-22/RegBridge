package com.regbridge.core.environment;

import com.regbridge.core.security.AuthenticatedUser;
import com.regbridge.core.user.UserRole;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/environment: anyone (the login page shows the badge before anyone logs in). */
@RestController
public class EnvironmentController {

	private final EnvironmentService service;

	public EnvironmentController(EnvironmentService service) {
		this.service = service;
	}

	@GetMapping("/api/environment")
	public AppEnvironment environment(@AuthenticationPrincipal AuthenticatedUser user) {
		return service.environment(user != null && user.role() != UserRole.service);
	}
}
