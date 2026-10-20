package com.regbridge.core.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.common.audit.AuditEvent;
import org.junit.jupiter.api.Test;

/** The sentences of a user's history for the cases the HTTP flow (AuthenticationFlowTest) doesn't produce. */
class UserHistoryServiceTest {

	private static final UUID USER = UUID.randomUUID();
	private static final UUID ADMIN = UUID.randomUUID();

	@Test
	void aSeedRowHasNoActor() {
		var described = UserHistoryService.describe(event("INSERT", null, null,
				"{\"role\":\"admin\",\"must_change_password\":false}"), USER);
		assertThat(described.kind()).isEqualTo("created");
		assertThat(described.summary())
				.isEqualTo("Created as admin (no actor recorded: seed data or set up directly in the database).");
	}

	@Test
	void anAdminWhoNoLongerExistsIsNamedByIdAndOtherChangesAreJustUpdates() {
		var described = UserHistoryService.describe(new AuditEvent(1, "UPDATE", Instant.now(), ADMIN, null,
				"{\"display_name\":\"Old\"}", "{\"display_name\":\"New\"}", "[]"), USER);
		assertThat(described.kind()).isEqualTo("updated");
		assertThat(described.summary()).isEqualTo("Updated by user " + ADMIN + " (no longer in app_user).");
	}

	@Test
	void aWrongCurrentPasswordWhenChangingOnesOwnIsSaidSo() {
		var described = UserHistoryService.describe(event("UPDATE", USER, "{\"failed_login_count\":1}",
				"{\"failed_login_count\":2}"), USER);
		assertThat(described.summary()).isEqualTo("Wrong password (2 in a row) when changing their own password.");
	}

	@Test
	void auditTimestampsAreShownInUtcAndAnythingElseAsStored() {
		assertThat(UserHistoryService.utc("2026-10-19T21:05:00.123456+05:30")).isEqualTo("2026-10-19T15:35:00.123456Z");
		assertThat(UserHistoryService.utc("not a time")).isEqualTo("not a time");
	}

	private static AuditEvent event(String action, UUID actor, String oldData, String newData) {
		return new AuditEvent(1, action, Instant.now(), actor, actor == null ? null : "Someone", oldData, newData, "[]");
	}
}
