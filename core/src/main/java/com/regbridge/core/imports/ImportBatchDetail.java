package com.regbridge.core.imports;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.regbridge.core.impact.WordDiff;
import com.regbridge.core.requirement.ContextPiece;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * GET /api/imports/{id} and the result of every import write: the batch, its document, each item with what
 * confirming it does, and previews of the effect.
 *
 * @param kind             "new_version" (of an existing regulation) or "new_regulation"
 * @param origin           "manual" (a reviewer entered it) or "ai_suggested" (the AI service proposed it from the
 *                         document's text; a person always decides it)
 * @param regulation       the existing regulation, or (once confirmed) the one created; null while a new one is pending
 * @param newRegulation    the metadata of a new regulation; null for a new version
 * @param newCoverageCells coverage cells the new sections will add (new items x products of the same kind)
 * @param notInBatch       while pending: current sections of the regulation that this import leaves as they are
 */
public record ImportBatchDetail(
		UUID id,
		ImportStatus status,
		String kind,
		String origin,
		RegulationRef regulation,
		NewRegulationRef newRegulation,
		DocumentRef document,
		Person createdBy,
		Instant createdAt,
		Person reviewer,
		Instant reviewedAt,
		String reviewComment,
		UUID snapshotId,
		Counts counts,
		long newCoverageCells,
		List<Item> items,
		List<SectionRef> notInBatch,
		boolean synthetic) {

	@Schema(name = "ImportBatchDetailRegulationRef")
	public record RegulationRef(UUID id, String citation, String title) {
	}

	public record NewRegulationRef(String regulatorCode, String citation, String title, String docType,
			LocalDate publishedDate, LocalDate effectiveDate, String url) {
	}

	/**
	 * @param textExtraction what extracting its text gave (null: stored before extraction existed)
	 * @param pageCount its pages, for page images (null when unknown)
	 */
	public record DocumentRef(UUID id, String sha256, String fileName, String contentType, long sizeBytes,
			String sourceUrl, DocumentText.Status textExtraction, Integer pageCount) {
	}

	@Schema(name = "ImportBatchDetailPerson")
	public record Person(UUID id, String name) {
	}

	/** JSON: {"new", "changed", "unchanged", "retire"} ("new" is a Java keyword). */
	@Schema(name = "ImportBatchDetailCounts")
	public record Counts(@JsonProperty("new") long new_, long changed, long unchanged, long retire) {
	}

	/**
	 * @param matchedRequirement the current requirement this item replaces, keeps or retires (null for new)
	 * @param diff               changed items: word-level diff from the current wording to the new one; empty for
	 *                           the others (a list is never null)
	 * @param impactPreview      changed and retired items: what rests on the requirement that stops being current
	 * @param createdRequirementId once confirmed: the requirement row created for this item (new, changed)
	 * @param page                 where the text is (found by the verbatim check), else the page the maker gave
	 * @param verbatim             the automatic verbatim check; null for retire items and items older than the check
	 * @param correctedFromOcrBy   who corrected OCR errors in this text against the page image (the batch's maker); null
	 *                             when the text wasn't corrected from OCR
	 * @param makerNote            the maker's note for the checker (e.g. the AI service's "line-end hyphen kept"); null
	 *                             when there is none
	 * @param context              the words printed around the text that it needs (headings, cross-references, lead-ins),
	 *                             never part of verbatimText; empty when there are none
	 */
	@Schema(name = "ImportBatchDetailItem")
	public record Item(
			UUID id,
			int position,
			String section,
			ImportItemAction action,
			Integer page,
			String origin,
			BigDecimal confidence,
			String verbatimText,
			SectionRef matchedRequirement,
			List<WordDiff.Segment> diff,
			ImpactPreview impactPreview,
			UUID createdRequirementId,
			Verbatim verbatim,
			Person correctedFromOcrBy,
			String makerNote,
			List<ContextPiece> context) {
	}

	/**
	 * Is the item's text in its document's extracted text?
	 *
	 * @param pageTo  found: the last page it spans (the first is the item's page)
	 * @param ocr     the page's text is OCR: recognition errors are possible, compare with the page image
	 * @param note    not found / not checked: where the closest passage is and where it differs, or why there was nothing
	 *                to compare with; found: set if the text is on another page than the maker gave
	 * @param signOff not found / not checked: the confirming reviewer's sign-off (null until given)
	 */
	@Schema(name = "ImportBatchDetailVerbatim")
	public record Verbatim(VerbatimCheck.Status status, Integer pageTo, boolean ocr, String note, SignOff signOff) {
	}

	/** A reviewer compared the item with the page and signed it off, with their reason. */
	@Schema(name = "ImportBatchDetailSignOff")
	public record SignOff(String reason, Person by, Instant at) {
	}

	public record SectionRef(UUID requirementId, String section, Boolean current) {
	}

	/**
	 * approvedMappings and confirmedNotApplicable become change-impact items once the batch is confirmed;
	 * pendingMappings stay on the old wording (no longer in coverage) and should be decided or redone.
	 */
	public record ImpactPreview(long approvedMappings, long confirmedNotApplicable, long pendingMappings) {
	}
}
