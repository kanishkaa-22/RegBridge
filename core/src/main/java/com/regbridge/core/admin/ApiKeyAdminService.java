package com.regbridge.core.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.web.ApiProblemException;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.imports.DataKind;
import com.regbridge.core.security.ApiKeys;
import com.regbridge.core.user.UserAccount;
import com.regbridge.core.user.UserAccounts;
import com.regbridge.core.user.UserAdminItem;
import com.regbridge.core.user.UserAlreadyExistsException;
import com.regbridge.core.user.UserNotFoundException;
import com.regbridge.core.user.UserRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service accounts and their API keys, managed by an admin (audited with the admin as actor).
 * <ul>
 * <li>A service account is a user with role service and no password; it authenticates only with API keys.</li>
 * <li>A new key is shown once (the response); only its id and the SHA-256 of its secret are stored. It expires
 * after validDays (default 180, at most 365).</li>
 * <li>At most two keys per account work at a time, enough to rotate: create the new key, switch the service to it,
 * revoke the old one.</li>
 * <li>Revoking is final. Deactivating the account (POST /api/admin/users/{id}/deactivate) stops all its keys.</li>
 * </ul>
 */
@Service
public class ApiKeyAdminService {

	static final int DEFAULT_VALID_DAYS = 180;
	static final int MAX_VALID_DAYS = 365;
	static final int MAX_ACTIVE_KEYS = 2;
	static final int MAX_LABEL = 100;
	static final Set<String> STATUSES = ApiKeyQueries.STATUS_CONDITIONS.keySet();

	static final SortOptions SORT = SortOptions.of("k.id",
			List.of(SortOptions.key("createdAt", "k.createdAt"), SortOptions.nullableKey("expiresAt", "k.expiresAt")),
			Sort.by(Sort.Direction.DESC, "createdAt"));

	private static final Logger log = LoggerFactory.getLogger(ApiKeyAdminService.class);

	private final UserAccounts accounts;
	private final ApiKeyQueries keys;
	private final TransactionSettings transactionSettings;
	private final DataKind dataKind;
	private final Clock clock;

	public ApiKeyAdminService(UserAccounts accounts, ApiKeyQueries keys, TransactionSettings transactionSettings,
			DataKind dataKind, Clock clock) {
		this.accounts = accounts;
		this.keys = keys;
		this.transactionSettings = transactionSettings;
		this.dataKind = dataKind;
		this.clock = clock;
	}

	/** 409: the account can't get a key (not a service account, inactive, or already two working keys). */
	public static class ApiKeyNotAllowedException extends ApiProblemException {

		ApiKeyNotAllowedException(String type, String title, String detail, UUID serviceAccountId) {
			super(HttpStatus.CONFLICT, type, title, detail);
			property("serviceAccountId", serviceAccountId);
		}
	}

	/** 409: the key was revoked already. */
	public static class ApiKeyAlreadyRevokedException extends ApiProblemException {

		ApiKeyAlreadyRevokedException(ApiKeyItem key) {
			super(HttpStatus.CONFLICT, "api-key-already-revoked", "API key already revoked",
					"API key %s was revoked at %s by %s.".formatted(key.keyId(), key.revokedAt(), key.revokedByName()));
			property("apiKeyId", key.id());
		}
	}

	@Transactional
	public UserAdminItem createServiceAccount(UUID adminId, ApiKeyRequests.CreateServiceAccount body) {
		if (body == null) {
			throw new InvalidInputException("Body {\"email\", \"displayName\"} is required.");
		}
		String email = UserAdminService.validEmail(body.email());
		String displayName = UserAdminService.validDisplayName(body.displayName());
		transactionSettings.auditActor(adminId);
		if (accounts.emailExists(email)) {
			throw new UserAlreadyExistsException(email);
		}
		Instant now = clock.instant();
		UserAccount account = UserAccount.create(email, displayName, UserRole.service, !dataKind.real(), null, false, now);
		accounts.add(account);
		log.info("Admin {} created service account {}", adminId, account.getId());
		return UserAdminItem.of(account, now);
	}

	@Transactional
	public ApiKeyItem.Created createKey(UUID adminId, UUID serviceAccountId, ApiKeyRequests.CreateApiKey body) {
		String label = body == null ? null : body.label();
		if (label == null || label.isBlank()) {
			throw new InvalidInputException("Field 'label' is required (what the key is for, e.g. \"ai-service prod\").");
		}
		if (label.strip().length() > MAX_LABEL) {
			throw new InvalidInputException("Field 'label' has at most %d characters.".formatted(MAX_LABEL));
		}
		int validDays = body.validDays() == null ? DEFAULT_VALID_DAYS : body.validDays();
		if (validDays < 1 || validDays > MAX_VALID_DAYS) {
			throw new InvalidInputException("Field 'validDays' must be 1 to %d; got %d.".formatted(MAX_VALID_DAYS, validDays));
		}
		transactionSettings.auditActor(adminId);
		// the account row is locked, so two requests can't both pass the "two working keys" check
		UserAccount account = accounts.findForUpdate(serviceAccountId)
				.orElseThrow(() -> new UserNotFoundException(serviceAccountId));
		if (account.getRole() != UserRole.service) {
			throw new ApiKeyNotAllowedException("not-a-service-account", "Not a service account",
					"Only a service account gets API keys; '%s' has role %s.".formatted(account.getDisplayName(),
							account.getRole()), serviceAccountId);
		}
		if (!account.isActive()) {
			throw new ApiKeyNotAllowedException("service-account-inactive", "Service account inactive",
					"Service account '%s' is inactive; reactivate it first.".formatted(account.getDisplayName()),
					serviceAccountId);
		}
		Instant now = clock.instant();
		if (keys.activeCount(serviceAccountId, now) >= MAX_ACTIVE_KEYS) {
			throw new ApiKeyNotAllowedException("too-many-active-keys", "Too many active keys",
					"Service account '%s' already has %d working keys; revoke one first.".formatted(
							account.getDisplayName(), MAX_ACTIVE_KEYS), serviceAccountId);
		}
		ApiKeys.NewKey generated = ApiKeys.generate();
		ServiceApiKey key = ServiceApiKey.create(serviceAccountId, generated.keyId(), generated.secretHash(),
				label.strip(), adminId, now, now.plus(Duration.ofDays(validDays)), account.isSynthetic());
		keys.add(key);
		log.info("Admin {} created API key {} for service account {}", adminId, generated.keyId(), serviceAccountId);
		return new ApiKeyItem.Created(keys.item(key.getId(), now).orElseThrow(), generated.key());
	}

	@Transactional
	public ApiKeyItem revoke(UUID adminId, UUID keyId) {
		transactionSettings.auditActor(adminId);
		ServiceApiKey key = keys.findForUpdate(keyId).orElseThrow(() -> new ResourceNotFoundException("api-key", keyId));
		Instant now = clock.instant();
		if (key.getRevokedAt() != null) {
			throw new ApiKeyAlreadyRevokedException(keys.item(keyId, now).orElseThrow());
		}
		key.revoke(adminId, now);
		log.info("Admin {} revoked API key {}", adminId, key.getKeyId());
		return keys.item(keyId, now).orElseThrow();
	}

	@Transactional(readOnly = true)
	public PageResponse<ApiKeyItem> list(UUID serviceAccountId, String status, Pageable pageable) {
		if (status != null && !STATUSES.contains(status)) {
			throw new InvalidInputException("Parameter 'status' must be one of: active, expired, revoked; got '%s'."
					.formatted(status));
		}
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		return PageResponse.of(keys.list(serviceAccountId, status, clock.instant(), sort, pageable), sort.applied());
	}

	@Transactional(readOnly = true)
	public ApiKeyItem get(UUID id) {
		return keys.item(id, clock.instant()).orElseThrow(() -> new ResourceNotFoundException("api-key", id));
	}
}
