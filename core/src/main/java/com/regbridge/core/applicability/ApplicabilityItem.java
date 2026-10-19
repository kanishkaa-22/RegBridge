package com.regbridge.core.applicability;

import java.time.Instant;
import java.util.UUID;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One applicability record (GET /api/applicability, /{id}, and the result of every write).
 *
 * @param active       true for a not_applicable record that coverage currently uses: on the current
 *                     wording, and pending (shown as "under_review") or confirmed and not withdrawn by a
 *                     confirmed withdrawal. Withdrawal records are never active themselves.
 * @param supersedesId for a withdrawal: the not_applicable decision it withdraws; null otherwise
 * @param withdrawal   for a not_applicable decision: its pending or confirmed withdrawal, or null
 * @param carriedForwardFrom the decision on older wording this one was carried forward from, or null
 */
public record ApplicabilityItem(
		UUID id,
		ApplicabilityKind kind,
		ApplicabilityStatus status,
		boolean active,
		RequirementRef requirement,
		ProductRef product,
		String reason,
		Person createdBy,
		Instant createdAt,
		Person reviewer,
		Instant reviewedAt,
		String reviewComment,
		UUID supersedesId,
		WithdrawalRef withdrawal,
		boolean synthetic,
		UUID carriedForwardFrom) {

	/** current = false: the decision belongs to old wording and no longer counts in coverage. */
	@Schema(name = "ApplicabilityItemRequirementRef")
	public record RequirementRef(UUID id, String citation, String section, boolean current) {
	}

	@Schema(name = "ApplicabilityItemProductRef")
	public record ProductRef(UUID id, String code) {
	}

	/** A user; name is null if the user no longer exists (audit rows outlive users). */
	@Schema(name = "ApplicabilityItemPerson")
	public record Person(UUID id, String name) {
	}

	public record WithdrawalRef(UUID id, ApplicabilityStatus status) {
	}

	static ApplicabilityItem of(ApplicabilityRow row) {
		boolean withdrawn = row.withdrawalStatus() == ApplicabilityStatus.confirmed;
		boolean active = row.kind() == ApplicabilityKind.not_applicable && row.requirementCurrent()
				&& row.status() != ApplicabilityStatus.rejected && !withdrawn;
		return new ApplicabilityItem(row.id(), row.kind(), row.status(), active,
				new RequirementRef(row.requirementId(), row.citation(), row.section(), row.requirementCurrent()),
				new ProductRef(row.productId(), row.productCode()),
				row.reason(),
				new Person(row.createdById(), row.createdByName()), row.createdAt(),
				row.reviewerId() == null ? null : new Person(row.reviewerId(), row.reviewerName()),
				row.reviewedAt(), row.reviewComment(), row.supersedesId(),
				row.withdrawalId() == null ? null : new WithdrawalRef(row.withdrawalId(), row.withdrawalStatus()),
				row.synthetic(), row.carriedForwardFrom());
	}
}
