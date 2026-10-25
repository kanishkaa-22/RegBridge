package com.regbridge.core.imports;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Body of POST /api/imports: one document into one regulation. Exactly one of regulationId (a new version of
 * an existing regulation) and newRegulation. Items are the document's sections with their verbatim text
 * (the English version of a bilingual IRDAI document). retireSections: current sections of the regulation
 * that the new version removes (sections not listed and not in the items stay current).
 */
public record CreateImportRequest(
		UUID documentId,
		UUID regulationId,
		NewRegulation newRegulation,
		List<Item> items,
		List<String> retireSections) {

	public record NewRegulation(String regulatorCode, String citation, String title, String docType,
			LocalDate publishedDate, LocalDate effectiveDate, String url) {
	}

	/**
	 * @param matchRequirementId optional: the current requirement this item replaces (e.g. a renumbered section);
	 *                           without it, items are matched by section
	 * @param forceNew           optional ("new": true): the item must be a new section
	 * @param correctedFromOcr   optional: the maker corrected OCR errors in this text against the page image (only for
	 *                           a document with OCR pages); the item records it and who corrected it
	 */
	@Schema(name = "CreateImportRequestItem")
	public record Item(String section, String verbatimText, Integer page, UUID matchRequirementId,
			@JsonProperty("new") Boolean forceNew, Boolean correctedFromOcr) {

		public Item(String section, String verbatimText, Integer page, UUID matchRequirementId, Boolean forceNew) {
			this(section, verbatimText, page, matchRequirementId, forceNew, null);
		}
	}
}
