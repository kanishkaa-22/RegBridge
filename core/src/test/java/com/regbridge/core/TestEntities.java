package com.regbridge.core;

import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.mapping.Mapping;
import com.regbridge.core.mapping.MappingOrigin;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.UserRole;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

/**
 * Builds entities for unit tests. Entities have no public constructors or setters
 * (on purpose), so tests fill the fields by reflection.
 */
public final class TestEntities {

	private TestEntities() {
	}

	public static AppUser user(String displayName, UserRole role, boolean active, boolean synthetic) {
		AppUser user = instantiate(AppUser.class);
		ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(user, "email", displayName.toLowerCase().replace(' ', '.') + "@test.local");
		ReflectionTestUtils.setField(user, "displayName", displayName);
		ReflectionTestUtils.setField(user, "role", role);
		ReflectionTestUtils.setField(user, "active", active);
		ReflectionTestUtils.setField(user, "synthetic", synthetic);
		return user;
	}

	public static Mapping pendingMapping(boolean synthetic) {
		Mapping mapping = instantiate(Mapping.class);
		ReflectionTestUtils.setField(mapping, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(mapping, "status", MappingStatus.pending);
		ReflectionTestUtils.setField(mapping, "origin", MappingOrigin.ai_suggested);
		ReflectionTestUtils.setField(mapping, "synthetic", synthetic);
		return mapping;
	}

	public static Mapping pendingMappingCreatedBy(AppUser creator) {
		Mapping mapping = pendingMapping(true);
		ReflectionTestUtils.setField(mapping, "createdBy", creator);
		return mapping;
	}

	public static Mapping decidedMapping(MappingStatus status, AppUser reviewer, Instant reviewedAt, String comment) {
		Mapping mapping = pendingMapping(true);
		ReflectionTestUtils.setField(mapping, "status", status);
		ReflectionTestUtils.setField(mapping, "reviewer", reviewer);
		ReflectionTestUtils.setField(mapping, "reviewedAt", reviewedAt);
		ReflectionTestUtils.setField(mapping, "comment", comment);
		return mapping;
	}

	private static <T> T instantiate(Class<T> type) {
		try {
			return ReflectionUtils.accessibleConstructor(type).newInstance();
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
