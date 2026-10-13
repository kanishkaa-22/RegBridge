package com.regbridge.core.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.audit.AuditEvent;
import com.regbridge.core.common.audit.AuditQueries;
import com.regbridge.core.common.audit.AuditQueries.AuditedTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Service-layer unit test of the summaries and the current state. No Spring, no database. */
@ExtendWith(MockitoExtension.class)
class MappingHistoryServiceTest {

	private static final UUID MAPPING = UUID.fromString("007ea986-be0c-4856-9c55-d8c5980f6220");
	private static final UUID A = UUID.fromString("17708d35-ebe2-5b24-afac-8dc575a1db47");
	private static final UUID B = UUID.fromString("62437ca3-149a-5837-bfa8-6b09250b5cd8");
	private static final Instant AT = Instant.parse("2026-10-10T05:11:53Z");

	@Mock
	private AuditQueries auditQueries;

	@Mock
	private MappingHistoryQueries historyQueries;

	@InjectMocks
	private MappingHistoryService service;

	// ---------------- summaries ----------------

	@Test
	void aiSuggestionShowsItsRationaleAndFlags() {
		assertThat(MappingHistoryService.summary(insert(A, "Synthetic AI service",
				"{\"status\": \"pending\", \"origin\": \"ai_suggested\", \"confidence\": 0.720, "
						+ "\"rationale\": \"CGL-G02 sets a resolution target\", "
						+ "\"flags\": [\"number_mismatch: 15 days vs 14 days\", \"low_confidence\"]}")))
				.isEqualTo("Suggested by Synthetic AI service (AI, confidence 0.720): “CGL-G02 sets a resolution target”. "
						+ "Flags: number_mismatch: 15 days vs 14 days; low_confidence.");
	}

	@Test
	void aiSuggestionKeepsTheConfidenceAsWritten() {
		assertThat(MappingHistoryService.summary(insert(A, "Synthetic data seeder",
				"{\"status\": \"pending\", \"origin\": \"ai_suggested\", \"confidence\": 0.610}")))
				.isEqualTo("Suggested by Synthetic data seeder (AI, confidence 0.610).");
	}

	@Test
	void manualWithAndWithoutNote() {
		assertThat(MappingHistoryService.summary(insert(A, "Synthetic Reviewer A",
				"{\"status\": \"pending\", \"origin\": \"manual\", \"note\": \"Covers it.\"}")))
				.isEqualTo("Created by Synthetic Reviewer A (manual) with note “Covers it.”");
		assertThat(MappingHistoryService.summary(insert(A, "Synthetic Reviewer A",
				"{\"status\": \"pending\", \"origin\": \"manual\", \"note\": null}")))
				.isEqualTo("Created by Synthetic Reviewer A (manual) without a note.");
	}

	@Test
	void importedAndAlreadyDecidedInserts() {
		assertThat(MappingHistoryService.summary(insert(A, "Importer", "{\"status\": \"approved\", \"origin\": \"imported\"}")))
				.isEqualTo("Imported by Importer. Inserted already approved.");
	}

	@Test
	void approvalWithAndWithoutCommentAndRejectionWithReason() {
		assertThat(MappingHistoryService.summary(update(B, "Synthetic Reviewer B", "pending", "approved", "Checked.")))
				.isEqualTo("Approved by Synthetic Reviewer B with comment “Checked.”");
		assertThat(MappingHistoryService.summary(update(B, "Synthetic Reviewer B", "pending", "approved", null)))
				.isEqualTo("Approved by Synthetic Reviewer B without a comment.");
		assertThat(MappingHistoryService.summary(update(B, "Synthetic Reviewer B", "pending", "rejected", "Wrong form.")))
				.isEqualTo("Rejected by Synthetic Reviewer B: “Wrong form.”");
	}

	@Test
	void otherUpdatesListTheChangedFields() {
		AuditEvent event = new AuditEvent(2, "UPDATE", AT, A, "Synthetic Reviewer A",
				"{\"status\": \"approved\"}", "{\"status\": \"approved\"}",
				"[{\"field\": \"confidence\", \"old\": 0.5, \"new\": 0.6}]");

		assertThat(MappingHistoryService.summary(event)).isEqualTo("Updated by Synthetic Reviewer A: confidence.");
	}

	@Test
	void deleteNoActorAndFormerUser() {
		AuditEvent delete = new AuditEvent(3, "DELETE", AT, null, null, "{\"status\": \"pending\"}", null, "[]");
		AuditEvent byFormerUser = insert(A, null, "{\"status\": \"pending\", \"origin\": \"manual\"}");

		assertThat(MappingHistoryService.summary(delete))
				.isEqualTo("Deleted by an unknown actor. No actor was recorded (app.user_id was not set).");
		assertThat(MappingHistoryService.summary(byFormerUser))
				.isEqualTo("Created by user " + A + " (no longer in app_user) (manual) without a note.");
	}

	@Test
	void quotedTextGetsAFullStopOnlyWhenItHasNone() {
		assertThat(MappingHistoryService.quoted("Checked")).isEqualTo("“Checked”.");
		assertThat(MappingHistoryService.quoted("Checked.")).isEqualTo("“Checked.”");
		assertThat(MappingHistoryService.quoted("Really?")).isEqualTo("“Really?”");
	}

	// ---------------- history and current state ----------------

	@Test
	void currentStateComesFromTheLatestEventWithLabels() {
		when(auditQueries.historyById(AuditedTable.mapping, MAPPING)).thenReturn(List.of(
				insert(A, "Synthetic Reviewer A", state("pending", null, null)),
				new AuditEvent(2, "UPDATE", AT.plusSeconds(3), B, "Synthetic Reviewer B", state("pending", null, null),
						state("approved", B, "2026-10-10T10:41:56.420576+05:30"), "[]")));
		when(historyQueries.labels(any(), any(), any(), any(), any())).thenReturn(new MappingHistoryQueries.Labels(
				"Synthetic Reviewer A", "Synthetic Reviewer B", "SYN-IRA/REG/2025/03", "Regulation 17(1)",
				"SYN-CVP", "CVP-W01", 2, null, null));

		MappingHistory result = service.history(MAPPING);

		assertThat(result.events()).hasSize(2);
		MappingHistory.Current current = result.current();
		assertThat(current.status()).isEqualTo(MappingStatus.approved);
		assertThat(current.reviewer()).isEqualTo(new MappingHistory.Person(B, "Synthetic Reviewer B"));
		assertThat(current.reviewedAt()).isEqualTo(Instant.parse("2026-10-10T05:11:56.420576Z"));   // +05:30 → UTC
		assertThat(current.confidence()).isEqualByComparingTo("0.870");
		assertThat(current.confidence().scale()).isEqualTo(3);
		assertThat(current.artifact().code()).isEqualTo("CVP-W01");
		assertThat(current.lastAuditId()).isEqualTo(2);
		assertThat(current.deleted()).isFalse();
	}

	@Test
	void deletedMappingUsesTheStateBeforeTheDelete() {
		when(auditQueries.historyById(AuditedTable.mapping, MAPPING)).thenReturn(List.of(
				insert(A, "Synthetic Reviewer A", state("pending", null, null)),
				new AuditEvent(2, "DELETE", AT, A, "Synthetic Reviewer A", state("pending", null, null), null, "[]")));
		when(historyQueries.labels(any(), any(), any(), any(), any())).thenReturn(
				new MappingHistoryQueries.Labels("Synthetic Reviewer A", null, null, null, null, null, null, null, null));

		MappingHistory.Current current = service.history(MAPPING).current();

		assertThat(current.deleted()).isTrue();
		assertThat(current.status()).isEqualTo(MappingStatus.pending);
		assertThat(current.reviewer()).isNull();
	}

	@Test
	void noAuditEventsIs404AndNoLabelsAreLookedUp() {
		when(auditQueries.historyById(AuditedTable.mapping, MAPPING)).thenReturn(List.of());

		assertThatThrownBy(() -> service.history(MAPPING)).isInstanceOf(MappingNotFoundException.class);
		verifyNoInteractions(historyQueries);
	}

	// ---------------- helpers ----------------

	private static AuditEvent insert(UUID actor, String actorName, String newData) {
		return new AuditEvent(1, "INSERT", AT, actor, actorName, null, newData, "[]");
	}

	private static AuditEvent update(UUID actor, String actorName, String oldStatus, String newStatus, String comment) {
		return new AuditEvent(2, "UPDATE", AT, actor, actorName, "{\"status\": \"" + oldStatus + "\"}",
				"{\"status\": \"" + newStatus + "\", \"comment\": " + (comment == null ? "null" : "\"" + comment + "\"") + "}",
				"[]");
	}

	private static String state(String status, UUID reviewer, String reviewedAt) {
		return ("{\"status\": \"%s\", \"origin\": \"manual\", \"confidence\": 0.870, \"created_by\": \"%s\", "
				+ "\"reviewer_id\": %s, \"reviewed_at\": %s, \"requirement_id\": \"%s\", \"artifact_id\": \"%s\", "
				+ "\"note\": \"Covers it.\", \"comment\": null, \"is_synthetic\": true}").formatted(
				status, A, reviewer == null ? "null" : "\"" + reviewer + "\"",
				reviewedAt == null ? "null" : "\"" + reviewedAt + "\"", UUID.randomUUID(), UUID.randomUUID());
	}
}
