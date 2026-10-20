package com.regbridge.core.admin;

import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.security.AuthenticatedUser;
import com.regbridge.core.user.ChangeRoleRequest;
import com.regbridge.core.user.CreateUserRequest;
import com.regbridge.core.user.UserAdminItem;
import com.regbridge.core.user.UserRole;
import com.regbridge.core.user.UserWithTemporaryPassword;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** User management (admins only, SecurityConfig). Users are never deleted. */
@RestController
@RequestMapping("/api/admin/users")
public class UserAdminController {

	private final UserAdminService service;
	private final UserHistoryService history;

	public UserAdminController(UserAdminService service, UserHistoryService history) {
		this.service = service;
		this.history = history;
	}

	/** GET /api/admin/users?role=&active=&page=&size=&sort=email|displayName|role|createdAt */
	@GetMapping
	public PageResponse<UserAdminItem> list(@RequestParam(required = false) UserRole role,
			@RequestParam(required = false) Boolean active, Pageable pageable) {
		return service.list(role, active, pageable);
	}

	@GetMapping("/{id}")
	public UserAdminItem get(@PathVariable UUID id) {
		return service.get(id);
	}

	/**
	 * GET /api/admin/users/{id}/history: who changed what on the account and when (created, role changes,
	 * deactivation, password resets, wrong passwords, lockouts, unlocks), oldest first, from the audit log.
	 */
	@GetMapping("/{id}/history")
	public UserHistory history(@PathVariable UUID id) {
		return history.history(id);
	}

	/**
	 * POST /api/admin/users, body {"email", "displayName", "role": admin|reviewer|viewer}: 201 with the user and a
	 * temporary password (shown only here; it must be changed at the first login). 409 if the email exists.
	 */
	@PostMapping
	public ResponseEntity<UserWithTemporaryPassword> create(@AuthenticationPrincipal AuthenticatedUser admin,
			@RequestBody(required = false) CreateUserRequest body) {
		UserWithTemporaryPassword created = service.create(admin.id(), body);
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
						.buildAndExpand(created.user().id()).toUri())
				.body(created);
	}

	/** POST /api/admin/users/{id}/role, body {"role": ...}: ends the user's sessions. */
	@PostMapping("/{id}/role")
	public UserAdminItem changeRole(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
			@RequestBody(required = false) ChangeRoleRequest body) {
		return service.changeRole(admin.id(), id, body == null ? null : body.role());
	}

	/** POST /api/admin/users/{id}/deactivate: ends the user's sessions (and stops a service account's keys). */
	@PostMapping("/{id}/deactivate")
	public UserAdminItem deactivate(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id) {
		return service.deactivate(admin.id(), id);
	}

	@PostMapping("/{id}/reactivate")
	public UserAdminItem reactivate(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id) {
		return service.reactivate(admin.id(), id);
	}

	/** POST /api/admin/users/{id}/reset-password: a new temporary password, shown once; ends the user's sessions. */
	@PostMapping("/{id}/reset-password")
	public UserWithTemporaryPassword resetPassword(@AuthenticationPrincipal AuthenticatedUser admin,
			@PathVariable UUID id) {
		return service.resetPassword(admin.id(), id);
	}

	/** POST /api/admin/users/{id}/unlock: ends a lockout early. */
	@PostMapping("/{id}/unlock")
	public UserAdminItem unlock(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id) {
		return service.unlock(admin.id(), id);
	}
}
