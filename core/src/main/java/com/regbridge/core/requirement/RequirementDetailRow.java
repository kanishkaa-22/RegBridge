package com.regbridge.core.requirement;

import java.time.Instant;
import java.util.UUID;

/** Flat result of the requirement detail query (requirement + regulation + regulator in one statement). */
public record RequirementDetailRow(
		UUID id,
		String section,
		String verbatimText,
		String context,
		String source,
		String url,
		Instant retrievalDate,
		boolean current,
		UUID supersedesId,
		boolean synthetic,
		UUID regulationId,
		String regulationCitation,
		String regulationTitle,
		String regulationDocType,
		String regulatorCode,
		boolean regulationSynthetic) {
}
