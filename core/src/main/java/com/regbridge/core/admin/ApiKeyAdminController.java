package com.regbridge.core.admin;

import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.security.AuthenticatedUser;
import com.regbridge.core.user.UserAdminItem;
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

/** Service accounts and API keys (admins only, SecurityConfig). */
@RestController
@RequestMapping("/api/admin")
public class ApiKeyAdminController {

	private final ApiKeyAdminService service;

	public ApiKeyAdminController(ApiKeyAdminService service) {
		this.service = service;
	}

	/**
	 * POST /api/admin/service-accounts, body {"email", "displayName"}: 201, a user with role service and no
	 * password (it authenticates with API keys). Managed like any user at /api/admin/users/{id} (deactivate etc.).
	 */
	@PostMapping("/service-accounts")
	public ResponseEntity<UserAdminItem> createServiceAccount(@AuthenticationPrincipal AuthenticatedUser admin,
			@RequestBody(required = false) ApiKeyRequests.CreateServiceAccount body) {
		UserAdminItem created = service.createServiceAccount(admin.id(), body);
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentContextPath().path("/api/admin/users/{id}")
						.buildAndExpand(created.id()).toUri())
				.body(created);
	}

	/**
	 * POST /api/admin/service-accounts/{id}/api-keys, body {"label", "validDays"}: 201 with the key's details and,
	 * this once, the full key ("apiKey"). 409 if the account isn't an active service account or already has two
	 * working keys.
	 */
	@PostMapping("/service-accounts/{id}/api-keys")
	public ResponseEntity<ApiKeyItem.Created> createKey(@AuthenticationPrincipal AuthenticatedUser admin,
			@PathVariable UUID id, @RequestBody(required = false) ApiKeyRequests.CreateApiKey body) {
		ApiKeyItem.Created created = service.createKey(admin.id(), id, body);
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentContextPath().path("/api/admin/api-keys/{id}")
						.buildAndExpand(created.key().id()).toUri())
				.body(created);
	}

	/** GET /api/admin/api-keys?serviceAccountId=&status=active|expired|revoked&page=&size=&sort=createdAt|expiresAt */
	@GetMapping("/api-keys")
	public PageResponse<ApiKeyItem> list(@RequestParam(required = false) UUID serviceAccountId,
			@RequestParam(required = false) String status, Pageable pageable) {
		return service.list(serviceAccountId, status, pageable);
	}

	@GetMapping("/api-keys/{id}")
	public ApiKeyItem get(@PathVariable UUID id) {
		return service.get(id);
	}

	/** POST /api/admin/api-keys/{id}/revoke: final; the key stops working at once. */
	@PostMapping("/api-keys/{id}/revoke")
	public ApiKeyItem revoke(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id) {
		return service.revoke(admin.id(), id);
	}
}
