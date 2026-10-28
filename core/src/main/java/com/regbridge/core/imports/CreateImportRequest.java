package com.regbridge.core.imports;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.regbridge.core.requirement.ContextPiece;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Body of POST /api/imports: one document into one regulation. Exactly one of regulationId (a new version of
 * an existing regulation) and newRegulation. Items are the document's sections with their verbatim text
 * (the English version of a bilingual IRDAI document). retireSections: current sections of the regulation
 * that the new version removes (sections not listed and not in the items stay current). A reviewer's batch has
 * origin manual; the AI service's (proposed from the document's text) ai_suggested.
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
	 *                           a document with OCR pages); the item records it and who corrected it. Never from the AI
	 *                           service: correcting against the page image is a person's act
	 * @param makerNote          optional: a note for the checker about this item (at most 2000 characters), e.g. the AI
	 *                           service's "line-end hyphen kept in ...: check against the page"
	 * @param context            optional: the words printed around the text that it needs to be understood (headings,
	 *                           cross-references, lead-ins), each as printed; never part of verbatimText (V15). Checked
	 *                           against the document like the text; stored on the requirement at confirmation
	 */
	@Schema(name = "CreateImportRequestItem")
	public record Item(String section, String verbatimText, Integer page, UUID matchRequirementId,
			@JsonProperty("new") Boolean forceNew, Boolean correctedFromOcr, String makerNote, List<ContextPiece> context) {

		public Item(String section, String verbatimText, Integer page, UUID matchRequirementId, Boolean forceNew) {
			this(section, verbatimText, page, matchRequirementId, forceNew, null, null, null);
		}

		public Item(String section, String verbatimText, Integer page, UUID matchRequirementId, Boolean forceNew,
				Boolean correctedFromOcr) {
			this(section, verbatimText, page, matchRequirementId, forceNew, correctedFromOcr, null, null);
		}

		public Item(String section, String verbatimText, Integer page, UUID matchRequirementId, Boolean forceNew,
				Boolean correctedFromOcr, String makerNote) {
			this(section, verbatimText, page, matchRequirementId, forceNew, correctedFromOcr, makerNote, null);
		}
	}
}
